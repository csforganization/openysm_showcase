package org.openysm.showcase.client.renderer;

import org.openysm.showcase.capability.ProjectileCapability;
import org.openysm.showcase.publication.client.ShowcaseAttachments;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.phys.Vec3;

public class CustomFishingHookRenderer {
    public static boolean tryRenderCustomHook(FishingHook fishingHook, EntityRenderState state, float partialTick, PoseStack poseStack, SubmitNodeCollector bufferSource, int packedLight) {
        return ProjectileCapability.get(fishingHook).map(cap -> {
            ShowcaseAttachments.prepareForRender(cap);
            if (cap.isModelInitialized() && cap.isModelReady()) {
                fishingHook.setXRot(0.0f);
                fishingHook.xRotO = 0.0f;
                RendererManager.getProjectileRenderer().render(cap.getEntity(), state, partialTick, poseStack, bufferSource, packedLight);
                if (state instanceof net.minecraft.client.renderer.entity.state.FishingHookRenderState fishingState
                        && fishingState.lineOriginOffset != null) {
                    renderFishingLine(fishingState.lineOriginOffset, poseStack, bufferSource);
                }
                return false;
            }
            return true;
        }).orElse(true);
    }

    private static void renderFishingLine(Vec3 offset, PoseStack poses, SubmitNodeCollector collector) {
        float width = Minecraft.getInstance().gameRenderer.gameRenderState().windowRenderState.appropriateLineWidth;
        collector.submitCustomGeometry(poses, RenderTypes.lines(), (pose, buffer) -> {
            for (int i = 0; i < 16; i++) {
                float t0 = i / 16f, t1 = (i + 1) / 16f;
                float x0 = (float) offset.x * t0, x1 = (float) offset.x * t1;
                float y0 = height((float) offset.y, t0), y1 = height((float) offset.y, t1);
                float z0 = (float) offset.z * t0, z1 = (float) offset.z * t1;
                float dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
                float length = Mth.sqrt(dx * dx + dy * dy + dz * dz);
                if (length == 0f) continue;
                buffer.addVertex(pose, x0, y0, z0).setColor(0xff000000)
                        .setNormal(pose, dx / length, dy / length, dz / length).setLineWidth(width);
                buffer.addVertex(pose, x1, y1, z1).setColor(0xff000000)
                        .setNormal(pose, dx / length, dy / length, dz / length).setLineWidth(width);
            }
        });
    }

    private static float height(float end, float t) {
        return end * (t * t + t) * 0.5f + 0.25f;
    }
}
