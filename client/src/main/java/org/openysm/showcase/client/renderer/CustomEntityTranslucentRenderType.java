package org.openysm.showcase.client.renderer;

import org.openysm.showcase.mixin.client.RenderTypeInvoker;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

import java.util.function.Function;

public final class CustomEntityTranslucentRenderType {
    // Vanilla's culled translucent type targets the item framebuffer. YSM's
    // other translucent faces use the normal entity target, even in previews.
    private static final Function<Identifier, RenderType> CULLED = Util.memoize(texture ->
            RenderTypeInvoker.openysm_showcase$create("openysm_entity_translucent_cull",
                    RenderSetup.builder(RenderPipelines.ENTITY_TRANSLUCENT_CULL)
                            .withTexture("Sampler0", texture).useLightmap().useOverlay()
                            .affectsCrumbling().sortOnUpload()
                            .setOutline(RenderSetup.OutlineProperty.AFFECTS_OUTLINE)
                            .createRenderSetup()));

    private CustomEntityTranslucentRenderType() {}

    public static RenderType get(Identifier identifier) { return RenderTypes.entityTranslucent(identifier); }
    public static RenderType culled(Identifier identifier) { return CULLED.apply(identifier); }
}
