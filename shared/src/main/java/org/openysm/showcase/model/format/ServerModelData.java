package org.openysm.showcase.model.format;

import org.openysm.showcase.util.FileTypeUtil;
import net.minecraft.resources.Identifier;

import java.util.HashSet;
import java.util.Set;

public class ServerModelData {
    // 模型的目錄名稱
    private final String modelId;
    private final ServerAnimationInfo serverAnimationInfo;
    private Set<Identifier> entityTypes;
    private Set<Identifier> excludedEntityTypes;
    private final ServerModelInfo info;
    private final boolean isCustomSkinModel; // 可能係
    private final String sourceFingerprint;

    // 拋射物 例如箭 三叉戟 之類的 材質在textures minecraft:arrow ....
    private Object[] projectiles;
    // 坐騎 例如 船 礦車 馬 minecraft:horse ....
    private Object[] vehicles;

    public ServerModelData(String modelId, ServerAnimationInfo serverAnimationInfo, Object[] projectiles, Object[] vehicles,
                           ServerModelInfo info, boolean encrypted, String sourceFingerprint) {
        this.modelId = modelId;
        this.serverAnimationInfo = serverAnimationInfo;
        this.projectiles = projectiles;
        this.vehicles = vehicles;
        this.info = info;
        this.isCustomSkinModel = encrypted;
        this.sourceFingerprint = sourceFingerprint;
    }

    public String getSourceFingerprint() {
        return sourceFingerprint;
    }

    public String getModelId() {
        return this.modelId;
    }

    public ServerAnimationInfo getModelInfo() {
        return this.serverAnimationInfo;
    }

    public synchronized Set<Identifier> getEntityTypes() {
        if (entityTypes == null) {
            entityTypes = resolveTypes(projectiles);
            this.projectiles = null;
        }
        return this.entityTypes;
    }

    public synchronized Set<Identifier> getExcludedEntityTypes() {
        if (excludedEntityTypes == null) {
            excludedEntityTypes = resolveTypes(vehicles);
            this.vehicles = null;
        }
        return this.excludedEntityTypes;
    }

    private static Set<Identifier> resolveTypes(Object[] groups) {
        if (groups == null || groups.length == 0) return Set.of();
        var result = new HashSet<Identifier>();
        for (Object group : groups) {
            if (group instanceof String[] ids) result.addAll(FileTypeUtil.resolveEntityTypes(ids));
        }
        return result;
    }

    public ServerModelInfo getLoadedModelData() {
        return this.info;
    }

    public boolean isCustomSkinModel() {
        return this.isCustomSkinModel;
    }

}
