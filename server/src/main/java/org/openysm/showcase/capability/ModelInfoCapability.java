package org.openysm.showcase.capability;

import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.sync.PlayerStateSynchronizer;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.network.message.S2CSetModelAndTexturePacket;
import org.openysm.showcase.network.message.FeedbackData;
import org.openysm.showcase.capability.fabric.ModelInfoCapabilityImpl;
import it.unimi.dsi.fastutil.ints.Int2ReferenceMap;
import it.unimi.dsi.fastutil.ints.Int2ReferenceOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2FloatArrayMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.apache.commons.lang3.tuple.Pair;

import java.util.Optional;

public class ModelInfoCapability {

    public static Optional<ModelInfoCapability> get(Player player) {
        return ModelInfoCapabilityImpl.get(player);
    }

    private String modelId;

    private String selectTexture;

    private boolean mandatory;

    private Int2ReferenceOpenHashMap<Object2FloatOpenHashMap<String>> molangStorage;

    private PlayerStateSynchronizer animSync;

    private boolean disabled;

    private boolean dirty;

    public ModelInfoCapability() {
        Pair<String, String> defaultModelConfig = ServerModelManager.getDefaultModelConfig();
        this.modelId = defaultModelConfig.getLeft();
        this.selectTexture = defaultModelConfig.getRight();
        this.molangStorage = new Int2ReferenceOpenHashMap<>();
        this.animSync = new PlayerStateSynchronizer();
        this.disabled = false;
    }

    public void setModelAndTexture(String str, String str2) {
        if (this.modelId.equals(str) && this.selectTexture.equals(str2)) {
            return;
        }
        this.modelId = str;
        this.selectTexture = str2;
        markDirty();
    }

    public void resetToDefault() {
        Pair<String, String> pair = ServerModelManager.getDefaultModelConfig();
        setModelAndTexture(pair.getLeft(), pair.getRight());
    }

    public void copyFrom(ModelInfoCapability source) {
        this.molangStorage = source.molangStorage;
        this.modelId = source.modelId;
        this.selectTexture = source.selectTexture;
        this.mandatory = source.mandatory;
        this.animSync = source.animSync;
        this.disabled = source.disabled;
        markDirty();
    }

    public String getModelId() {
        return this.modelId;
    }

    public String getSelectTexture() {
        return this.selectTexture;
    }

    public void setSelectTexture(String str) {
        this.selectTexture = str;
        markDirty();
    }

    public void setDisabled(boolean disabled) {
        if (this.disabled != disabled) {
            this.disabled = disabled;
            markDirty();
        }
    }

    public void playAnimation(ServerPlayer serverPlayer, String str) {
        this.animSync.syncModelSwitch(serverPlayer, !this.dirty, str);
    }

    public void stopAnimation(ServerPlayer serverPlayer) {
        this.animSync.syncModelSwitch(serverPlayer, !this.dirty, StringPool.EMPTY);
    }

    public Optional<S2CSetModelAndTexturePacket> createSyncMessage(ServerPlayer serverPlayer, boolean fullSync) {
        if (ServerModelManager.isBuiltinDefaultModel(this.modelId)) {
            // The preinstalled default has no directory body or server MoLang hash. The
            // full player-state snapshot is still needed to start tracking and send deltas.
            return Optional.of(new S2CSetModelAndTexturePacket(serverPlayer.getId(), this.modelId, this.selectTexture,
                    this.disabled, this.animSync.buildFullSyncMessage(serverPlayer, fullSync)));
        }
        return ServerModelManager.getModelDefinition(this.modelId).map(model -> {
            int hash = model.getLoadedModelData().getHashId();
            return new S2CSetModelAndTexturePacket(serverPlayer.getId(), this.modelId, this.selectTexture, this.disabled,
                    this.animSync.buildFullSyncMessage(serverPlayer, fullSync).setMolangVars(hash, variables(hash)));
        });
    }

    private Object2FloatOpenHashMap<String> variables(int hash) {
        return molangStorage.computeIfAbsent(hash, ignored -> new Object2FloatOpenHashMap<>(0));
    }

    public Optional<Object2FloatOpenHashMap<String>> getMolangVars() {
        return ServerModelManager.getModelDefinition(modelId).map(model -> variables(model.getLoadedModelData().getHashId()));
    }

    public boolean applyFeedback(ServerPlayer serverPlayer, FeedbackData feedbackData) {
        var model = ServerModelManager.getModelDefinition(modelId).orElse(null);
        int hash = feedbackData.entityId();
        if (model == null || model.getLoadedModelData().getHashId() != hash
                || feedbackData.stringValues().isEmpty()) return false;
        var stored = variables(hash);
        Object2FloatArrayMap<String> accepted = null;
        for (var entry : feedbackData.stringValues().object2FloatEntrySet()) {
            String key = entry.getKey();
            float value = entry.getFloatValue();
            if (!FeedbackData.validValue(key, value)) continue;
            // The first explicit zero is meaningful even though fastutil returns zero for a missing key.
            if (stored.containsKey(key)) {
                if (Float.compare(stored.getFloat(key), value) == 0) continue;
            } else if (stored.size() >= FeedbackData.MAX_VALUES) continue;
            stored.put(key, value);
            if (accepted == null) accepted = new Object2FloatArrayMap<>();
            accepted.put(key, value);
        }
        if (accepted == null) return false;
        this.animSync.syncMolangVars(serverPlayer, !this.dirty, hash, accepted);
        return true;
    }

    public void retainAnimationKeys(IntSet intSet) {
        ObjectIterator objectIteratorFastIterator = this.molangStorage.int2ReferenceEntrySet().fastIterator();
        while (objectIteratorFastIterator.hasNext()) {
            if (!intSet.contains(((Int2ReferenceMap.Entry) objectIteratorFastIterator.next()).getIntKey())) {
                objectIteratorFastIterator.remove();
            }
        }
    }

    public PlayerStateSynchronizer getAnimSync() {
        return this.animSync;
    }

    public boolean isDisabled() {
        return this.disabled;
    }

    public void markDirty() {
        this.dirty = true;
    }

    public boolean isDirty() {
        return this.dirty;
    }

    public void clearDirty() {
        this.dirty = false;
    }

    public void setMandatory(boolean mandatory) {
        if (this.mandatory != mandatory) {
            this.mandatory = mandatory;
            markDirty();
        }
    }

    public boolean hasAppearanceOverride() {
        return mandatory || disabled;
    }

    public boolean isMandatory() {
        return this.mandatory;
    }

    public CompoundTag serializeNBT() {
        CompoundTag compoundTag = new CompoundTag();
        compoundTag.putString("model_id", this.modelId);
        compoundTag.putString("select_texture", this.selectTexture);
        compoundTag.putBoolean("mandatory", this.mandatory);
        compoundTag.putBoolean("disabled", this.disabled);
        CompoundTag compoundTag2 = new CompoundTag();
        this.molangStorage.int2ReferenceEntrySet().fastForEach(entry -> {
            CompoundTag compoundTag3 = new CompoundTag();
            entry.getValue().object2FloatEntrySet().fastForEach(entry2 -> {
                compoundTag3.putFloat(entry2.getKey(), entry2.getFloatValue());
            });
            compoundTag2.put(String.valueOf(entry.getIntKey()), compoundTag3);
        });
        compoundTag.put("molang_storage", compoundTag2);
        return compoundTag;
    }

    public void deserializeNBT(CompoundTag compoundTag) {
        this.modelId = compoundTag.getString("model_id").orElse("");
        this.selectTexture = compoundTag.getString("select_texture").orElse("");
        if (this.selectTexture.length() > 4 && this.selectTexture.toLowerCase().endsWith(".png")) {
            this.selectTexture = this.selectTexture.substring(0, this.selectTexture.length() - 4);
        }
        this.mandatory = compoundTag.getBoolean("mandatory").orElse(false);
        this.disabled = compoundTag.getBoolean("disabled").orElse(false);
        this.molangStorage.clear();
        CompoundTag compound = compoundTag.getCompound("molang_storage").orElseGet(CompoundTag::new);
        for (String str : compound.keySet()) {
            int index;
            try {
                index = Integer.parseInt(str);
            } catch (NumberFormatException ignored) {
                continue; // A damaged variable group must not block player login.
            }
            CompoundTag group = compound.getCompound(str).orElse(null);
            if (group == null) continue;
            var values = variables(index);
            for (String key : group.keySet()) {
                if (values.size() >= FeedbackData.MAX_VALUES) break;
                float value = group.getFloat(key).orElse(Float.NaN);
                if (FeedbackData.validValue(key, value)) values.put(key, value);
            }
        }
    }
}
