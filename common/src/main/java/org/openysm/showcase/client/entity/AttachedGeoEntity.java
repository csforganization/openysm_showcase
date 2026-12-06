package org.openysm.showcase.client.entity;

import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatMaps;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.molang.runtime.Int2FloatOpenHashMapStruct;
import org.openysm.showcase.molang.runtime.Struct;
import org.openysm.showcase.publication.LookProtocol.Appearance;

/** Keeps the public attachment separate from the directory model ID and properties. */
public abstract class AttachedGeoEntity<T extends Entity> extends GeoEntity<T> {
    private Player attachmentOwner;
    private Appearance attachmentLook;
    private ModelAssembly attachmentAssembly;
    private Struct attachmentRoaming;
    private Int2FloatMap attachmentScalars = Int2FloatMaps.EMPTY_MAP;
    private int lastAttachmentSeen;

    protected AttachedGeoEntity(T entity) {
        super(entity, true);
    }

    public final void markAttachmentSeen(int tick) {
        this.lastAttachmentSeen = tick;
    }

    public final int lastAttachmentSeen() {
        return this.lastAttachmentSeen;
    }

    public final boolean matchesAttachment(Player owner, Appearance look, ModelAssembly assembly) {
        return owner == this.attachmentOwner && this.attachmentLook != null
                && look.revision() == this.attachmentLook.revision() && assembly == this.attachmentAssembly;
    }

    public final void bindAttachment(Player owner, Appearance look, ModelAssembly assembly) {
        boolean modelChanged = !matchesAttachment(owner, look, assembly);
        boolean valuesChanged = modelChanged || (look != this.attachmentLook
                && !look.values().equals(this.attachmentLook.values()));
        if (modelChanged || valuesChanged || !isModelReady()) awaitAsyncResult();
        if (modelChanged) clearModel();
        if (valuesChanged) {
            var roaming = new Int2FloatOpenHashMap();
            var scalars = new Int2FloatOpenHashMap();
            look.values().forEach((name, value) -> {
                if (name.startsWith("v.roaming.") && name.length() > 10) {
                    int key = StringPool.getName(name.substring(10));
                    if (key != StringPool.NONE) roaming.put(key, value.floatValue());
                } else if (name.startsWith("v.") && name.length() > 2 && name.indexOf('.', 2) < 0
                        && !name.equals("v.roaming")) {
                    int key = StringPool.getName(name.substring(2));
                    if (key != StringPool.NONE) scalars.put(key, value.floatValue());
                }
            });
            this.attachmentRoaming = new Int2FloatOpenHashMapStruct(roaming);
            this.attachmentScalars = scalars;
        }
        this.attachmentOwner = owner;
        this.attachmentLook = look;
        this.attachmentAssembly = assembly;
        if (modelChanged || !isModelReady()) refreshModel();
    }

    public final void clearAttachment() {
        if (this.attachmentAssembly == null) return;
        awaitAsyncResult();
        this.attachmentOwner = null;
        this.attachmentLook = null;
        this.attachmentAssembly = null;
        this.attachmentRoaming = null;
        this.attachmentScalars = Int2FloatMaps.EMPTY_MAP;
        clearModel();
        if (isDebugMode() && super.isModelInitialized()) refreshModel();
    }

    @Override
    protected final ModelAssembly activeModelOverride() {
        return this.attachmentAssembly;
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
            if (!this.attachmentScalars.isEmpty()) getEvaluationContext().applyShowcaseScalars(this.attachmentScalars);
        } else {
            getEvaluationContext().setRoamingProperties(directoryProperties);
        }
    }
}
