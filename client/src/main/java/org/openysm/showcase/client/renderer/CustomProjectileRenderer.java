package org.openysm.showcase.client.renderer;

import org.openysm.showcase.capability.ProjectileCapability;
import org.openysm.showcase.publication.client.ShowcaseAttachments;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.projectile.Projectile;

public class CustomProjectileRenderer {
    public static boolean renderProjectile(Projectile projectile, EntityRenderState state, float partialTick, PoseStack poseStack, SubmitNodeCollector multiBufferSource, int packedLight) {
        return ProjectileCapability.get(projectile).map(cap -> {
            ShowcaseAttachments.prepareForRender(cap);
            if (cap.isModelInitialized() && cap.isModelReady()) {
                RendererManager.getProjectileRenderer().render(cap.getEntity(), state, partialTick, poseStack, multiBufferSource, packedLight);
                return false;
            }
            return true;
        }).orElse(true);
    }
}
