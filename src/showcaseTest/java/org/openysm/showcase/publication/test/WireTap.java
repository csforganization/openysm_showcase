package org.openysm.showcase.publication.test;

import org.openysm.showcase.client.entity.AttachedGeoEntity;
import org.openysm.showcase.client.entity.GeoEntity;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.publication.LookProtocol;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import org.openysm.showcase.internal.api.network.fabric.YSMPayload;
import net.minecraft.world.entity.player.Player;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Counts sent/received protocol records at the Minecraft TCP connection boundary. */
public final class WireTap {
    static final AtomicLong UP_BYTES = new AtomicLong();
    static final AtomicLong DOWN_BYTES = new AtomicLong();
    static final AtomicLong FIRST_BODY_MILLIS = new AtomicLong();
    static final AtomicLong LAST_BODY_MILLIS = new AtomicLong();
    static final AtomicLong HELLOS = new AtomicLong();
    static final AtomicInteger RESTORES = new AtomicInteger();
    static final AtomicInteger OFFERS = new AtomicInteger();
    private static final boolean DELAY_HELLO = Boolean.getBoolean("showcase.test.delayHello");
    static final boolean RELOAD_DIRECTORY = Boolean.getBoolean("showcase.test.reloadDirectory");
    private static volatile ServerboundCustomPayloadPacket heldDirectoryReply;
    private static final AtomicInteger DIRECTORY_OFFERS = new AtomicInteger();
    static final AtomicInteger DIRECTORY_REPLIES = new AtomicInteger();
    static final AtomicInteger DIRECTORY_FRAGMENTS = new AtomicInteger();
    public static final AtomicInteger PACK_CALLS = new AtomicInteger();
    static final AtomicInteger PUBLIC_SELECTS = new AtomicInteger();
    static final AtomicInteger PULLS = new AtomicInteger();
    static final AtomicInteger INSPECTION_PULLS = new AtomicInteger();
    static final AtomicInteger INSPECTION_STOPS = new AtomicInteger();
    static volatile PreviewObservation preview;
    static final AtomicInteger PAGES = new AtomicInteger();
    static volatile LookProtocol.Policy policy;
    static volatile LookProtocol.Appearance ownAppearance;
    static volatile LookProtocol.FormAction playerForm;
    static volatile LookProtocol.ManagerPage manager;
    static volatile LookProtocol.Inspection inspection;
    static volatile LookProtocol.PullFailed failure;
    static volatile LookProtocol.UploadResult upload;
    static final AtomicInteger CANCELLATION_PARTS = new AtomicInteger();
    static final long CANCEL_TEST_PULL = 1_000_001L;
    static final AtomicLong REMOTE_ACTION_SEEK = new AtomicLong(-1);
    static final AtomicInteger EXPIRED_ACTION_SEEKS = new AtomicInteger();
    static final AtomicInteger CUSTOM_SOUNDS = new AtomicInteger();
    private static final java.util.Map<UUID, MaidSound> MAID_SOUNDS = new java.util.concurrent.ConcurrentHashMap<>();
    record MaidSound(int count, long tick) {}
    static volatile AnimationObservation animation;
    static volatile MotionObservation motion;
    static WorldObservation world;
    private static String expectedWorldModel = "";
    private static String expectedWorldTexture = "";

    static void expectWorldLook(String model, String texture) {
        expectedWorldModel = model;
        expectedWorldTexture = texture;
    }

    private static String uploadBarrierLabel = "";
    private static LookProtocol.Offer heldOffer;

    static synchronized void armUploadBarrier(String label) {
        uploadBarrierLabel = label;
        heldOffer = null;
    }

    public static synchronized boolean holdUploadOffer(LookProtocol.Offer offer) {
        if (!offer.label().equals(uploadBarrierLabel)) return false;
        heldOffer = offer;
        return true;
    }

    static void releaseUploadOffer() {
        LookProtocol.Offer offer;
        synchronized (WireTap.class) {
            if (heldOffer == null) throw new IllegalStateException("No withheld model upload offer");
            offer = heldOffer;
            uploadBarrierLabel = "";
            heldOffer = null;
        }
        ClientPlayNetworking.send(new LookProtocol.ToServer(offer));
    }

    private static UUID cutoverTarget;
    private static String oldBody = "";
    private static String newBody = "";
    private static LookProtocol.Pull heldPull;
    private static boolean released;
    private static int waitingFrames;
    private static int newFrames;
    private static int wrongFrames;

    static float boneScale(GeoEntity<?> entity, String boneName) {
        if (entity == null || !entity.isModelReady() || entity.getCurrentModel() == null) return Float.NaN;
        var model = entity.getCurrentModel();
        var bones = model.getGeoModel().bakedBones();
        for (int i = 0; i < bones.size(); i++) {
            if (bones.get(i).name.equals(boneName)) return model.getMatrixData()[i * 12 + 6];
        }
        return Float.NaN;
    }

    private static int cartId = -1, arrowId = -1, cartDraws, arrowDraws, attachmentErrors, poseErrors;
    private static long oldRevision;
    private static ModelAssembly oldAssembly;

    static synchronized void armAttachments(int cart, int arrow, long revision, ModelAssembly assembly) {
        cartId = cart;
        arrowId = arrow;
        oldRevision = revision;
        oldAssembly = assembly;
        cartDraws = arrowDraws = attachmentErrors = poseErrors = 0;
    }

    public static synchronized void attachmentDraw(int id, boolean vanilla, AttachedGeoEntity<?> cap) {
        if (heldPull == null || (id != cartId && id != arrowId)) return;
        // Also cover transfer/decode after release for players, until the new assembly is available.
        if (released && (cartId < 0 || newFrames > 0
                || org.openysm.showcase.publication.client.ShowcaseClient.remoteAssembly(cutoverTarget) != null)) return;
        if (id == cartId) cartDraws++; else arrowDraws++;
        var owner = Minecraft.getInstance().level.getEntity(cutoverTarget);
        if (vanilla || owner == null || cap == null || !cap.matchesAttachment(owner, oldRevision, oldAssembly)) attachmentErrors++;
        else if (owner instanceof net.minecraft.world.entity.TamableAnimal && boneScale(cap, "roaming_probe") != 1.5f) poseErrors++;
    }

    static synchronized void armCutover(UUID target, String body) {
        cutoverTarget = target;
        oldBody = body;
        newBody = "";
        heldPull = null;
        released = false;
        waitingFrames = 0;
        newFrames = 0;
        wrongFrames = 0;
    }

    public static synchronized boolean holdCutoverPull(LookProtocol.Pull pull) {
        if (released || !pull.target().equals(cutoverTarget) || pull.inspectionId() != 0) return false;
        heldPull = pull;
        return true;
    }

    static void releaseCutover(String body) {
        LookProtocol.Pull pull;
        synchronized (WireTap.class) {
            if (heldPull == null || released) throw new IllegalStateException("No withheld appearance pull");
            pull = heldPull;
            newBody = body;
            released = true;
        }
        ClientPlayNetworking.send(new LookProtocol.ToServer(pull));
    }

    static synchronized void observeCutover(UUID target, String body) {
        if (!target.equals(cutoverTarget)) return;
        if (!newBody.isEmpty() && body.equals(newBody)) newFrames++;
        else if (body.equals(oldBody) && newFrames == 0) {
            if (heldPull != null && !released) waitingFrames++;
        } else wrongFrames++;
    }

    static synchronized void appendCutover(StringBuilder state) {
        state.append("heldUploadIntent=").append(heldOffer == null ? "" : heldOffer.intent()).append('\n');
        state.append("heldPullRevision=").append(heldPull == null ? "" : heldPull.revision()).append('\n')
                .append("cutoverCartDraws=").append(cartDraws).append('\n')
                .append("cutoverArrowDraws=").append(arrowDraws).append('\n')
                .append("cutoverPoseErrors=").append(poseErrors).append('\n')
                .append("cutoverAttachmentErrors=").append(attachmentErrors).append('\n')
                .append("cutoverWaitingFrames=").append(waitingFrames).append('\n')
                .append("cutoverNewFrames=").append(newFrames).append('\n')
                .append("cutoverWrongFrames=").append(wrongFrames).append('\n');
    }

    record WorldObservation(Player entity, Player viewer, int instance, long submissions, String model, String texture,
                            String firstModel, int mismatches, boolean dying, boolean textureMatches,
                            String action, String firstAction, String submittedTexture, float forearmWidth) {}

    public static long worldBodySubmissions() {
        return world == null ? 0 : world.submissions();
    }

    public static void observeWorldBody(Player player, String model, String texture, String action, boolean textureMatches) {
        observeWorldBody(player, model, texture, action, textureMatches, "", Float.NaN);
    }

    public static void observeWorldBody(Player player, String model, String texture, String action, boolean textureMatches,
                                        String submittedTexture, float forearmWidth) {
        if (!isPublisher(player.getUUID())) return;
        observeCutover(player.getUUID(), textureMatches ? model + ":" + texture : model + ":invalid");
        Player viewer = Minecraft.getInstance().player;
        WorldObservation last = world;
        boolean replaced = last == null || last.entity() != player || last.viewer() != viewer;
        boolean wrong = !expectedWorldModel.isEmpty() && (!model.equals(expectedWorldModel)
                || !texture.equals(expectedWorldTexture) || !textureMatches);
        int mismatches = (last == null ? 0 : last.mismatches()) + (wrong ? 1 : 0);
        world = new WorldObservation(player, viewer, last == null ? 1 : last.instance() + (replaced ? 1 : 0),
                last == null ? 1 : last.submissions() + 1, model, texture, replaced ? model : last.firstModel(),
                mismatches, player.isDeadOrDying(), textureMatches, action, replaced ? action : last.firstAction(), submittedTexture, forearmWidth);
    }
    record MotionObservation(String lastAction, String action, int graph, String main, float swing, float groundSpeed) {}

    public static void observeMotion(String action, int graph, String main, float swing, float groundSpeed) {
        MotionObservation previous = motion;
        motion = new MotionObservation(!action.isEmpty() || previous == null ? action : previous.lastAction(),
                action, graph, main, swing, groundSpeed);
    }
    private static final UUID PUBLISHER = net.minecraft.core.UUIDUtil.createOfflinePlayerUUID("Publisher");
    private static final UUID SELF = net.minecraft.core.UUIDUtil.createOfflinePlayerUUID(
            System.getProperty("showcase.test.role", "Publisher"));

    public static void actionSeek(UUID owner, String action, long elapsed) {
        if (!owner.equals(PUBLISHER)) return;
        if (action.equals("extra0")) REMOTE_ACTION_SEEK.compareAndSet(-1, elapsed);
        else if (action.equals("extra1")) EXPIRED_ACTION_SEEKS.incrementAndGet();
    }

    public static boolean isPublisher(UUID owner) {
        return PUBLISHER.equals(owner);
    }

    static volatile net.minecraft.world.entity.player.PlayerSkin fixtureSkin;

    public static net.minecraft.world.entity.player.PlayerSkin fixtureSkin(UUID owner) {
        return isPublisher(owner) ? fixtureSkin : null;
    }

    public static void observeAnimation(float entry, float exit, float running, float timeline, float nextUnit, float sync,
                                        boolean particle, String radio) {
        if (Float.isFinite(entry)) {
            animation = new AnimationObservation(entry, exit, running, timeline, nextUnit, sync, particle, radio);
        }
    }

    public static void observeMaidSound(UUID source) {
        var level = Minecraft.getInstance().level;
        if (level != null) {
            long tick = level.getLevelData().getGameTime();
            MAID_SOUNDS.compute(source, (id, last) -> new MaidSound(last == null ? 1 : last.count() + 1, tick));
        }
    }

    static MaidSound maidSounds(UUID source) {
        return MAID_SOUNDS.getOrDefault(source, new MaidSound(0, -1));
    }

    public static void observeSound() {
        CUSTOM_SOUNDS.incrementAndGet();
    }

    record AnimationObservation(float entry, float exit, float running, float timeline, float nextUnit, float sync,
                                boolean particle, String radio) { }

    record PreviewObservation(boolean model, String texture, UUID dummy, float yaw) {}

    public static void observePreview(boolean model, String texture, UUID dummy, float yaw) {
        preview = new PreviewObservation(model, texture, dummy, yaw);
    }

    private static void trace(String event) {
        System.out.println("[showcase-fixture " + System.currentTimeMillis() + "] " + event);
    }

    private WireTap() {}

    public static boolean withholdHello() {
        HELLOS.incrementAndGet();
        return DELAY_HELLO && !Signals.has("release-appearance-handshake");
    }

    public static boolean withholdDirectoryReply(ServerboundCustomPayloadPacket packet) {
        if (!RELOAD_DIRECTORY || !(packet.payload() instanceof YSMPayload payload)
                || payload.data().length == 0 || payload.data()[0] != 2 || packet == heldDirectoryReply) return false;
        if (DIRECTORY_REPLIES.incrementAndGet() != 1) return false;
        heldDirectoryReply = packet;
        Signals.write("directory-held", "first reply");
        return true;
    }

    /** Let the old reply reach the server just before the client processes its replacement offer. */
    public static void directoryOffer(Connection connection, ClientboundCustomPayloadPacket packet) {
        if (!RELOAD_DIRECTORY || !(packet.payload() instanceof YSMPayload payload) || payload.data().length == 0) return;
        if (Byte.toUnsignedInt(payload.data()[0]) == 255) DIRECTORY_FRAGMENTS.incrementAndGet();
        if (payload.data()[0] != 1 || DIRECTORY_OFFERS.incrementAndGet() != 2) return;
        if (heldDirectoryReply == null) throw new AssertionError("Reload happened before the first directory reply");
        connection.send(heldDirectoryReply);
        Signals.write("directory-released", "old reply after replacement offer");
    }

    public static void outgoing(LookProtocol.Request message) {
        switch (message) {
            case LookProtocol.Select select -> {
                if (select.mode() == LookProtocol.Mode.PUBLIC) PUBLIC_SELECTS.incrementAndGet();
            }
            case LookProtocol.Restore ignored -> RESTORES.incrementAndGet();
            case LookProtocol.Offer ignored -> OFFERS.incrementAndGet();
            case LookProtocol.UploadPart part -> UP_BYTES.addAndGet(part.bytes().length);
            case LookProtocol.Pull pull -> {
                PULLS.incrementAndGet();
                if (pull.inspectionId() > 0) INSPECTION_PULLS.incrementAndGet();
                trace("send pull %d for %s revision %d".formatted(pull.id(), pull.target(), pull.revision()));
            }
            case LookProtocol.PullAck ack -> trace("send ack %d at offset %d".formatted(ack.id(), ack.offset()));
            case LookProtocol.CancelPull cancel -> trace("send cancel %d".formatted(cancel.id()));
            case LookProtocol.Inspect inspect -> {
                if (inspect.target() == null) INSPECTION_STOPS.incrementAndGet();
            }
            default -> { }
        }
    }

    public static void incoming(LookProtocol.Reply message) {
        switch (message) {
            case LookProtocol.Policy p -> policy = p;
            case LookProtocol.ManagerPage page -> {
                manager = page;
                PAGES.incrementAndGet();
            }
            case LookProtocol.PullPart part -> {
                long now = System.currentTimeMillis();
                FIRST_BODY_MILLIS.compareAndSet(0, now);
                LAST_BODY_MILLIS.set(now);
                DOWN_BYTES.addAndGet(part.bytes().length);
                if (part.id() == CANCEL_TEST_PULL) CANCELLATION_PARTS.incrementAndGet();
                trace("receive part %d at offset %d (%d bytes)".formatted(part.id(), part.offset(), part.bytes().length));
            }
            case LookProtocol.PullFailed failed -> {
                failure = failed;
                trace("receive terminal %d (%s)".formatted(failed.id(), failed.status()));
            }
            case LookProtocol.Appearance look -> {
                if (SELF.equals(look.player())) ownAppearance = look;
                if (isPublisher(look.player())) trace("receive appearance %s at revision %d".formatted(look.kind(), look.revision()));
            }
            case LookProtocol.Gone gone -> {
                if (isPublisher(gone.player())) trace("receive gone at revision %d".formatted(gone.revision()));
            }
            case LookProtocol.Inspection result -> inspection = result;
            case LookProtocol.FormAction form -> {
                if (isPublisher(form.owner())) playerForm = form;
            }
            case LookProtocol.UploadResult result -> upload = result;
            default -> { }
        }
    }
}
