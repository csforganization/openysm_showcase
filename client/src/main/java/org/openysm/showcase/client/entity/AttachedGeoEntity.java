package org.openysm.showcase.client.entity;

import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.animation.molang.ShowcaseStateValues;
import org.openysm.showcase.molang.runtime.Int2FloatOpenHashMapStruct;
import org.openysm.showcase.molang.runtime.Struct;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Keeps the actor attachment separate from the directory model ID and properties. */
public abstract class AttachedGeoEntity<T extends Entity> extends GeoEntity<T> {
    private Binding attachment;
    private Int2FloatOpenHashMapStruct attachmentRoaming;
    private Map<Integer, Object> pendingValues = Map.of();
    private int lastAttachmentSeen;

    private record Binding(Entity owner, UUID uuid, long revision, ModelAssembly assembly, Map<String, ?> values,
                           @Nullable Int2FloatMap privateValues) {}

    protected AttachedGeoEntity(T entity) {
        super(entity, true);
    }

    public final void markAttachmentSeen(int tick) {
        this.lastAttachmentSeen = tick;
    }

    public final int lastAttachmentSeen() {
        return this.lastAttachmentSeen;
    }

    public final boolean matchesAttachment(Entity owner, long revision, ModelAssembly assembly) {
        Binding bound = this.attachment;
        return bound != null && owner == bound.owner() && owner.getUUID().equals(bound.uuid())
                && revision == bound.revision() && assembly == bound.assembly();
    }

    public final void bindAttachment(Entity owner, long revision, ModelAssembly assembly, Map<String, ?> values,
                                     boolean boundedSnapshot) {
        bindAttachment(owner, revision, assembly, values, boundedSnapshot, null);
    }

    public final void bindLocalAttachment(Entity owner, long revision, ModelAssembly assembly, Int2FloatMap values) {
        bindAttachment(owner, revision, assembly, Map.of(), false, values);
    }

    private void bindAttachment(Entity owner, long revision, ModelAssembly assembly, Map<String, ?> values,
                                boolean boundedSnapshot, @Nullable Int2FloatMap privateValues) {
        boolean modelChanged = !matchesAttachment(owner, revision, assembly);
        var previous = modelChanged ? null : this.attachment;
        boolean valuesChanged = previous == null || !values.equals(previous.values())
                || !Objects.equals(privateValues, previous.privateValues());
        if (valuesChanged || !isModelReady()) awaitAsyncResult();
        if (modelChanged) clearModel();
        if (valuesChanged) {
            this.attachment = new Binding(owner, owner.getUUID(), revision, assembly, values, privateValues);
            if (privateValues != null) {
                if (previous == null || previous.privateValues() == null) {
                    this.attachmentRoaming = new Int2FloatOpenHashMapStruct(new Int2FloatOpenHashMap(privateValues));
                } else {
                    this.attachmentRoaming.mergeLocalSnapshot(previous.privateValues(), privateValues);
                }
                this.pendingValues = Map.of();
            } else {
                var oldValues = previous == null ? Map.<String, Object>of() : previous.values();
                var changes = ShowcaseStateValues.changed(oldValues, values);
                if (previous == null) {
                    this.attachmentRoaming = new Int2FloatOpenHashMapStruct(changes.roaming());
                } else if (boundedSnapshot) {
                    // A values-only update must not reset this attachment's already-running controller state.
                    ShowcaseStateValues.updateRoaming(this.attachmentRoaming, oldValues, values, changes.roaming());
                } else {
                    this.attachmentRoaming = new Int2FloatOpenHashMapStruct(ShowcaseStateValues.changed(Map.of(), values).roaming());
                }
                this.pendingValues = changes.flat();
            }
        }
        if (modelChanged || !isModelReady()) refreshModel();
    }

    public final void clearAttachment() {
        if (this.attachment == null) return;
        awaitAsyncResult();
        this.attachment = null;
        this.attachmentRoaming = null;
        this.pendingValues = Map.of();
        clearModel();
        if (isDebugMode() && super.isModelInitialized()) refreshModel();
    }

    @Override
    protected final ModelAssembly activeModelOverride() {
        return this.attachment == null ? null : this.attachment.assembly();
    }

    @Override
    public final boolean isModelInitialized() {
        return hasTransientModel() || super.isModelInitialized();
    }

    @Override
    public boolean isModelReady() {
        return super.isModelReady() && getRenderShape().context == getModelAssembly();
    }

    @Override
    public final boolean supportsAsync() {
        // The render hook validates public ownership and assembly before any model effects run.
        return !hasTransientModel() && super.supportsAsync();
    }

    protected final void setAttachmentProperties(@Nullable Struct directoryProperties) {
        if (hasTransientModel()) {
            getEvaluationContext().setRoamingProperties(this.attachmentRoaming);
            if (!this.pendingValues.isEmpty()) {
                getEvaluationContext().applyShowcaseValues(this.pendingValues);
                this.pendingValues = Map.of();
            }
        } else {
            getEvaluationContext().setRoamingProperties(directoryProperties);
        }
    }
}
