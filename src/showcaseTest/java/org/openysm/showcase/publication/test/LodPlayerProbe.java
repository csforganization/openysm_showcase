package org.openysm.showcase.publication.test;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.entity.LivingAnimatable;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.client.gui.PlayerModelScreen;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Observes the four real body submissions without asking the renderer to build or sample anything. */
public final class LodPlayerProbe {
    private static final boolean ENABLED = Boolean.getBoolean("showcase.test.lodPlayer")
            && "ViewerA".equals(System.getProperty("showcase.test.role"));
    private static final String LOCAL_MODEL = "showcase-fixture";
    private static final String DIRECTORY_MODEL = "showcase-directory";
    private static final String TEXTURE = "surface";
    private static final int FRAMES = 80;
    private static final int DISTANCE_SQ = 8 * 8;
    private static final String HEADER = "frame,world_frame,kind,entity_id,animatable_id,model_id,preview,distance_sq,"
            + "mesh_id,original_mesh_id,mesh_quads,original_quads,texture_name,texture,expected_texture,"
            + "animation_thread,animation_tick,sample_pose,strand_rx,strand_ry,strand_rz,strand_tx,strand_ty,strand_tz,"
            + "strand_sx,strand_sy,strand_sz,original_mesh,authored_texture,draw_submissions,reuse_matches_sample,sample_world_frame,"
            + "body_seek_tick,body_entity_tick\n";
    private static final Map<AnimationEvent<?>, Evaluation> EVALUATIONS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<String> finished = new LinkedHashSet<>();
    private static volatile boolean trackingFrame;
    // All state other than trackingFrame and EVALUATIONS is render-thread only.
    private static String phase;
    private static Capture capture;
    private static long worldFrame;
    private static Body body;

    private LodPlayerProbe() {}

    public static void beginFrame() {
        if (!ENABLED) return;
        var client = Minecraft.getInstance();
        if (client.player == null || !"ViewerA".equals(client.player.getGameProfile().name())) return;
        String next = Signals.read("lod-player-phase");
        if (!"off".equals(next) && !"on".equals(next) && !"restored".equals(next)) {
            if (capture != null && !finished.contains(phase)) capture.report("Phase cleared before capture completed");
            phase = null;
            capture = null;
            return;
        }
        boolean enabled = "on".equals(next);
        if (GeneralConfig.LOD_OPTIMIZATION.get() != enabled) GeneralConfig.LOD_OPTIMIZATION.set(enabled);
        if (finished.contains(next)) return;
        if (!next.equals(phase)) {
            phase = next;
            capture = new Capture(next, enabled);
            capture.report("Waiting for four actual body outputs and the expected mesh detail");
        }
        if (!GeneralConfig.LOD_ANIMATION.get() || !GeneralConfig.LOD_GEOMETRY.get() || !GeneralConfig.LOD_DISTANCE_TRIGGER.get()
                || GeneralConfig.LOD_DISTANCE_BLOCKS.get() != 8 || GeneralConfig.LOD_CROWD_TRIGGER.get() || GeneralConfig.LOD_FPS_TRIGGER.get()) {
            capture.report("Expected staged LOD config: animation and geometry on; only distance trigger on at 8 blocks");
            return;
        }
        ++worldFrame;
        trackingFrame = true;
    }

    public static void endFrame() {
        if (!trackingFrame) return;
        trackingFrame = false;
        capture.endFrame();
    }

    /** The event is the one passed into the body renderer, including a worker result returned by GeoEntity. */
    public static void evaluated(AnimationEvent<?> event, boolean samplePose) {
        if (!trackingFrame || !(event.getAnimatable() instanceof LivingAnimatable<?> animatable)
                || !(animatable instanceof PlayerCapability || animatable instanceof PlayerPreviewEntity)) return;
        EVALUATIONS.put(event, new Evaluation(Thread.currentThread().getName(), event.getCurrentTick(), samplePose));
    }

    public static boolean beginBody(AnimatableEntity<?> animatable, AnimatedGeoModel model, GeoModel mesh,
                                    Identifier texture, AvatarRenderState state, AnimationEvent<?> event) {
        if (!trackingFrame || body != null || !(animatable instanceof LivingAnimatable<?> living)
                || !(living.getEntity() instanceof Player player) || !living.isModelReady()) return false;
        var client = Minecraft.getInstance();
        boolean preview = ModelPreviewRenderer.isPreview();
        String modelId = ClientModelCatalog.displayPath(living.getModelId());
        Kind kind;
        if (preview) {
            if (client.gui.screen() == null || client.gui.screen().getClass() != PlayerModelScreen.class
                    || ModelPreviewRenderer.isExtraPlayer()) return false;
            if (player == client.player && PlayerCapability.get(player).orElse(null) == living) kind = Kind.PICKER_CURRENT;
            else if (living instanceof PlayerPreviewEntity && PlayerPreviewEntity.isPreviewPlayer(player)) kind = Kind.PICKER_CARD;
            else return false;
        } else if (PlayerCapability.get(player).orElse(null) != living) {
            return false;
        } else if (player == client.player) {
            kind = Kind.SELF_WORLD;
        } else if ("Publisher".equals(player.getGameProfile().name())) {
            kind = Kind.PUBLISHER_WORLD;
        } else return false;

        var bundle = living.getModelAssembly().getAnimationBundle();
        GeoModel original = bundle.getMainModel();
        String expectedModel = kind == Kind.PUBLISHER_WORLD ? DIRECTORY_MODEL : LOCAL_MODEL;
        capture.observeCandidate(kind, modelId, mesh != original, state.distanceToCameraSq, expectedModel.equals(modelId));
        if (!expectedModel.equals(modelId)) return false;
        if (kind == Kind.PUBLISHER_WORLD) {
            var appearance = ShowcaseClient.appearance(player.getUUID());
            if (appearance == null || !DIRECTORY_MODEL.equals(appearance.model()) || !TEXTURE.equals(appearance.texture())) return false;
            // A forced look uses the public directory regardless of the peer's voluntary mode.
            if (appearance.kind() != LookProtocol.Kind.FORCED_DIRECTORY
                    && !(appearance.kind() == LookProtocol.Kind.DIRECTORY && appearance.mode() == LookProtocol.Mode.PUBLIC)) return false;
        }
        var authored = bundle.getTextures().get(TEXTURE);
        var expectedTexture = living.getTextureLocation();
        // The registered ID is already in vanilla's texture map. Don't load an unexpected ID as a side effect of observing it.
        boolean authoredTexture = authored != null && texture.equals(expectedTexture)
                && client.getTextureManager().getTexture(texture) == authored;
        Evaluation evaluation = event.getAnimatable() == animatable ? EVALUATIONS.remove(event) : null;
        body = new Body(kind, living, model, mesh, original, texture, expectedTexture,
                living.getCurrentTextureName(), modelId, preview, state.distanceToCameraSq, authoredTexture, evaluation,
                event.getCurrentTick(), event.getTickCount());
        return true;
    }

    public static void submitted(GeoModel mesh, float[] frozenAnimation) {
        if (body == null || body.mesh != mesh) return;
        ++body.submissions;
        if (body.submissions != 1) return; // surface passes share one frozen body pose
        int offset = capture.stats(mesh).strandOffset();
        if (offset >= 0 && frozenAnimation.length >= offset + 9) {
            body.strand = Arrays.copyOfRange(frozenAnimation, offset, offset + 9);
        }
    }

    public static void endBody() {
        Body submitted = body;
        body = null;
        if (submitted.submissions != 0 && capture.outputs.putIfAbsent(submitted.kind, submitted) != null) {
            capture.duplicates.add(submitted.kind);
        }
    }

    private enum Kind {
        SELF_WORLD("self_world"), PUBLISHER_WORLD("publisher_world"),
        PICKER_CURRENT("picker_current"), PICKER_CARD("picker_card");

        final String csv;

        Kind(String csv) {
            this.csv = csv;
        }
    }

    private record Evaluation(String thread, float tick, boolean sampled) {}
    private record MeshStats(int quads, int strandOffset) {}
    private record Pose(AnimatedGeoModel model, long frame, float[] strand) {}
    private record Candidate(String model, boolean differentMesh, double distanceSq, boolean expectedModel) {}

    private static final class Body {
        final Kind kind;
        final LivingAnimatable<?> animatable;
        final AnimatedGeoModel model;
        final GeoModel mesh;
        final GeoModel original;
        final Identifier texture;
        final Identifier expectedTexture;
        final String textureName;
        final String modelId;
        final boolean preview;
        final double distanceSq;
        final boolean authoredTexture;
        final Evaluation evaluation;
        final float seekTick;
        final int entityTick;
        int submissions;
        float[] strand;
        Boolean reuseMatchesSample;
        Long sampleWorldFrame;

        Body(Kind kind, LivingAnimatable<?> animatable, AnimatedGeoModel model, GeoModel mesh, GeoModel original,
             Identifier texture, Identifier expectedTexture, String textureName, String modelId, boolean preview,
             double distanceSq, boolean authoredTexture, Evaluation evaluation, float seekTick, int entityTick) {
            this.kind = kind;
            this.animatable = animatable;
            this.model = model;
            this.mesh = mesh;
            this.original = original;
            this.texture = texture;
            this.expectedTexture = expectedTexture;
            this.textureName = textureName;
            this.modelId = modelId;
            this.preview = preview;
            this.distanceSq = distanceSq;
            this.authoredTexture = authoredTexture;
            this.evaluation = evaluation;
            this.seekTick = seekTick;
            this.entityTick = entityTick;
        }
    }

    private static final class Capture {
        final String phase;
        final boolean enabled;
        final EnumMap<Kind, Body> outputs = new EnumMap<>(Kind.class);
        final EnumMap<Kind, Candidate> candidates = new EnumMap<>(Kind.class);
        final EnumSet<Kind> duplicates = EnumSet.noneOf(Kind.class);
        final EnumMap<Kind, Pose> lastSamples = new EnumMap<>(Kind.class);
        final Set<String> errors = new LinkedHashSet<>();
        final Map<GeoModel, MeshStats> meshes = new IdentityHashMap<>();
        final StringBuilder csv = new StringBuilder(HEADER);
        int frames;
        boolean capturing;
        String lastReport;

        Capture(String phase, boolean enabled) {
            this.phase = phase;
            this.enabled = enabled;
        }

        void observeCandidate(Kind kind, String model, boolean differentMesh, double distanceSq, boolean expectedModel) {
            var previous = candidates.get(kind);
            // Many cards may render in one frame; retain the target when it is among them.
            if (previous == null || expectedModel || !previous.expectedModel() || kind != Kind.PICKER_CARD) {
                candidates.put(kind, new Candidate(model, differentMesh, distanceSq, expectedModel));
            }
        }

        void endFrame() {
            try {
                if (outputs.size() != Kind.values().length || !duplicates.isEmpty()) {
                    if (capturing || worldFrame % 120 == 1) {
                        report("Incomplete frame " + worldFrame + ": observed=" + outputs.keySet() + "; repeated=" + duplicates);
                    }
                    restart();
                    return;
                }
                for (var output : outputs.values()) {
                    String error = validate(output);
                    if (error != null) errors.add(output.kind.csv + ": " + error);
                    if (!capturing && error != null) continue;
                    if (output.evaluation == null || output.strand == null) continue;
                    Pose sample = lastSamples.get(output.kind);
                    if (sample != null && sample.model() == output.model && !output.evaluation.sampled()) {
                        output.reuseMatchesSample = Arrays.equals(sample.strand(), output.strand);
                        output.sampleWorldFrame = sample.frame();
                    }
                    if (output.evaluation.sampled()) lastSamples.put(output.kind, new Pose(output.model, worldFrame, output.strand));
                }
                if (capturing) {
                    ++frames;
                    outputs.values().forEach(this::append);
                    if (frames == FRAMES) {
                        report("Captured " + FRAMES + " complete consecutive frames");
                        Signals.write("lod-player-" + phase + ".csv", csv.toString());
                        finished.add(phase);
                    }
                } else if (errors.isEmpty()) {
                    capturing = true;
                    report("Four body outputs proven; starting consecutive capture after world frame " + worldFrame);
                } else {
                    if (worldFrame % 120 == 1) report("Warming on frame " + worldFrame);
                    errors.clear(); // Startup can legitimately submit the original while the reduced mesh builds.
                }
            } finally {
                outputs.clear();
                duplicates.clear();
            }
        }

        private void restart() {
            if (!capturing && lastSamples.isEmpty()) return;
            capturing = false;
            frames = 0;
            csv.setLength(HEADER.length());
            lastSamples.clear();
            errors.clear();
        }

        private String validate(Body row) {
            boolean reduced = enabled && row.kind == Kind.PUBLISHER_WORLD;
            if (row.model.getGeoModel() != row.original || stats(row.original).quads() == 0) return "not the bundle's original body model";
            if (reduced ? row.mesh == row.original || stats(row.mesh).quads() >= stats(row.original).quads()
                    : row.mesh != row.original) return "unexpected selected mesh: " + stats(row.mesh).quads() + " of " + stats(row.original).quads() + " quads";
            if (!row.authoredTexture || !TEXTURE.equals(row.textureName) || !row.texture.equals(row.expectedTexture)) {
                return "unexpected texture " + row.textureName + " / " + row.texture + " (expected " + row.expectedTexture + ')';
            }
            if (!Double.isFinite(row.distanceSq) || row.distanceSq < 0 || !row.preview && row.distanceSq <= DISTANCE_SQ) {
                return "unexpected camera distance squared " + row.distanceSq;
            }
            if (row.strand == null) return "missing copied strand_0 pose";
            for (float value : row.strand) if (!Float.isFinite(value)) return "non-finite copied strand_0 pose";
            if (!reduced && row.evaluation != null && !row.evaluation.sampled()) return "explicit pose reuse on the full-detail body";
            return null;
        }

        MeshStats stats(GeoModel mesh) {
            return meshes.computeIfAbsent(mesh, model -> {
                int quads = 0, offset = -1;
                var bones = model.bakedBones();
                for (int i = 0; i < bones.size(); i++) {
                    var bone = bones.get(i);
                    if ("strand_0".equals(bone.name)) offset = i * 12;
                    for (var cube : bone.cubes) quads += cube.quads.size();
                }
                return new MeshStats(quads, offset);
            });
        }

        private void append(Body row) {
            Evaluation eval = row.evaluation;
            csv.append(frames).append(',').append(worldFrame).append(',').append(row.kind.csv).append(',')
                    .append(row.animatable.getEntity().getId()).append(',').append(System.identityHashCode(row.animatable)).append(',')
                    .append(row.modelId).append(',').append(row.preview).append(',').append(row.distanceSq).append(',')
                    .append(System.identityHashCode(row.mesh)).append(',').append(System.identityHashCode(row.original)).append(',')
                    .append(stats(row.mesh).quads()).append(',').append(stats(row.original).quads()).append(',')
                    .append(row.textureName).append(',').append(row.texture).append(',').append(row.expectedTexture).append(',');
            if (eval == null) csv.append(",,");
            else csv.append('"').append(eval.thread().replace("\"", "\"\"")).append('"').append(',')
                    .append(eval.tick()).append(',').append(eval.sampled());
            for (int i = 0; i < 9; i++) {
                csv.append(',');
                if (row.strand != null) csv.append(row.strand[i]);
            }
            csv.append(',').append(row.mesh == row.original).append(',').append(row.authoredTexture).append(',').append(row.submissions).append(',');
            if (row.reuseMatchesSample != null) csv.append(row.reuseMatchesSample);
            csv.append(',');
            if (row.sampleWorldFrame != null) csv.append(row.sampleWorldFrame);
            csv.append(',').append(row.seekTick).append(',').append(row.entityTick).append('\n');
        }

        void report(String detail) {
            String message = "phase=" + phase + "; lod=" + enabled + "; world_frame=" + worldFrame + '\n' + detail
                    + "\nlast_candidates=" + candidates + (errors.isEmpty() ? "" : "\n" + String.join("\n", errors));
            if (!message.equals(lastReport)) {
                lastReport = message;
                Signals.write("lod-player-probe-status", message + '\n');
                Signals.write("lod-player-" + phase + ".log", message + '\n');
            }
        }
    }

}
