package org.openysm.showcase.publication.test;

import org.openysm.showcase.publication.LookProtocol;
import java.util.UUID;
import net.minecraft.client.Minecraft;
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
    static final AtomicInteger OFFERS = new AtomicInteger();
    private static final boolean DELAY_HELLO = Boolean.getBoolean("showcase.test.delayHello");
    public static final AtomicInteger PACK_CALLS = new AtomicInteger();
    static final AtomicInteger PUBLIC_SELECTS = new AtomicInteger();
    static final AtomicInteger PULLS = new AtomicInteger();
    static final AtomicInteger INSPECTION_PULLS = new AtomicInteger();
    static final AtomicInteger INSPECTION_STOPS = new AtomicInteger();
    static volatile PreviewObservation preview;
    static final AtomicInteger PAGES = new AtomicInteger();
    static volatile LookProtocol.Policy policy;
    static volatile LookProtocol.Appearance ownAppearance;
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

    record WorldObservation(Player entity, Player viewer, int instance, long submissions, String model, String texture,
                            String firstModel, int mismatches, boolean dying, boolean textureMatches,
                            String action, String firstAction) {}

    public static long worldBodySubmissions() {
        return world == null ? 0 : world.submissions();
    }

    public static void observeWorldBody(Player player, String model, String texture, String action, boolean textureMatches) {
        if (!isPublisher(player.getUUID())) return;
        Player viewer = Minecraft.getInstance().player;
        WorldObservation last = world;
        boolean replaced = last == null || last.entity() != player || last.viewer() != viewer;
        boolean wrong = !expectedWorldModel.isEmpty() && (!model.equals(expectedWorldModel)
                || !texture.equals(expectedWorldTexture) || !textureMatches);
        int mismatches = (last == null ? 0 : last.mismatches()) + (wrong ? 1 : 0);
        world = new WorldObservation(player, viewer, last == null ? 1 : last.instance() + (replaced ? 1 : 0),
                last == null ? 1 : last.submissions() + 1, model, texture, replaced ? model : last.firstModel(),
                mismatches, player.isDeadOrDying(), textureMatches, action, replaced ? action : last.firstAction());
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

    public static void outgoing(LookProtocol.Request message) {
        switch (message) {
            case LookProtocol.Select select -> {
                if (select.mode() == LookProtocol.Mode.PUBLIC) PUBLIC_SELECTS.incrementAndGet();
            }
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
            case LookProtocol.UploadResult result -> upload = result;
            default -> { }
        }
    }
}
