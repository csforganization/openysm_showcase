package org.openysm.showcase.publication;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.OpenYsmShowcase;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Versioned independently of Showcase’s directory transport and runtime package. */
public final class LookProtocol {
    // v20 is the packed-only admission release; v19 and v17 remain wire-compatible peers.
    public static final int VERSION = 20;
    public static final int V19_VERSION = 19;
    /** Fixed compatibility floor: client 1.2.2 / server 1.2.1. Keep when adding later release dialects. */
    public static final int V17_VERSION = 17;
    public static final int CHUNK_BYTES = 24 * 1024;
    public static final int PULL_WINDOW = 8;
    public static final int BYTES_PER_MB = 1 << 20;
    public static final int MAX_UPLOAD_MB = 128;
    // Absolute packed-frame bound applies even when the server's configurable size limit is disabled.
    public static final int MAX_PACKED = 256 * BYTES_PER_MB;
    public static final int MAX_UPLOADS_GLOBAL = 32;
    public static final int MAX_UPLOAD_WINDOW = 8;
    public static final int MAX_PULLS_PER_CLIENT = 8;
    public static final int MAX_PULLS_GLOBAL = 64;
    public static final int DEFAULT_PUBLIC_LOOK_EXPIRY_DAYS = 14;
    public static final int MAX_PUBLIC_LOOK_EXPIRY_DAYS = 36_500;
    public static final int DEFAULT_MAID_DEATH_LOOK_EXPIRY_DAYS = 1;
    public static final int MAX_MAID_DEATH_LOOK_EXPIRY_DAYS = MAX_PUBLIC_LOOK_EXPIRY_DAYS;
    public static final Limits DEFAULT_LIMITS = new Limits(true, 0, 4, 4, 2, 16);
    public static final int MAX_ACTION_TICKS = 20 * 60 * 5;
    public static final int MAX_VALUES = 64;
    public static final int MAX_EVENT_ARGUMENTS = 16;
    public static final int PAGE_ROWS = 16;

    private LookProtocol() {}

    public enum Mode { VANILLA, LOCAL, PUBLIC }
    public enum Kind { VANILLA, DEFAULT, DIRECTORY, CUSTOM, FORCED_DIRECTORY, FORCED_VANILLA }
    public enum Dialect {
        CURRENT(VERSION, LookPackage.Profile.CURRENT), V19(V19_VERSION, LookPackage.Profile.V19),
        V17(V17_VERSION, LookPackage.Profile.V17);

        private final int version;
        public final LookPackage.Profile profile;
        Dialect(int version, LookPackage.Profile profile) { this.version = version; this.profile = profile; }
        public int version() { return version; }
    }

    private static final Mode[] MODES = Mode.values();
    private static final Kind[] KINDS = Kind.values();
    private static final int ACTION_FLAG = 1 << 5;
    private static final int HOLD_FLAG = 1 << 2;
    private static final int RESUMED_FLAG = 1 << 3;
    private static final int APPEARANCE_ACTION_SHIFT = 4;
    private static final int MAX_VALUE_KEY_LENGTH = 48;
    private static final int MAX_VALUE_TEXT_LENGTH = 128;
    private static final double MAX_VALUE_MAGNITUDE = 1_000_000;
    private static final String ROAMING_PREFIX = "v.roaming.";
    private static final HexFormat SHA256_HEX = HexFormat.of();

    public record Limits(boolean uploads, int maxUploadBytes, int uploadsGlobal, int uploadWindow,
                         int pullsPerClient, int pullsGlobal, boolean persistActions) {
        public Limits(boolean uploads, int maxUploadBytes, int uploadsGlobal, int uploadWindow, int pullsPerClient, int pullsGlobal) {
            this(uploads, maxUploadBytes, uploadsGlobal, uploadWindow, pullsPerClient, pullsGlobal, false);
        }

        public boolean valid() {
            return maxUploadBytes >= 0 && maxUploadBytes <= MAX_UPLOAD_MB * BYTES_PER_MB
                    && uploadsGlobal >= 1 && uploadsGlobal <= MAX_UPLOADS_GLOBAL
                    && uploadWindow >= 1 && uploadWindow <= MAX_UPLOAD_WINDOW
                    && pullsPerClient >= 1 && pullsPerClient <= MAX_PULLS_PER_CLIENT
                    && pullsGlobal >= 1 && pullsGlobal <= MAX_PULLS_GLOBAL;
        }

        public int packedLimit() {
            return maxUploadBytes == 0 ? MAX_PACKED : maxUploadBytes;
        }
    }

    public sealed interface Request permits Hello, Select, Offer, UploadPart, Pull, PullAck, CancelPull,
            Cosmetics, Manager, ChangeLimits, Revoke, RunModelEvent, RunFormAction, Inspect, Restore,
            MaidSelect, MaidAct, MaidValues, MaidForm, MaidEvent, MaidTexture, MaidQuery {}
    public record Hello(boolean localOnly, boolean maidModels) implements Request {}
    public record Select(long intent, Mode mode, String directory, String texture, boolean prepareUpload) implements Request {
        public Select(long intent, Mode mode, String directory, String texture) {
            this(intent, mode, directory, texture, false);
        }
    }
    public enum MaidAction { DIRECTORY, UPLOAD, RESET, CANCEL, VANILLA, LOCAL, PUBLIC, PLAYER_LOOK }
    /** Positive edit IDs use the corresponding negative intent for the shared upload lane. */
    /** PLAYER_LOOK carries the expected digest of the sender’s current approved player appearance in model. */
    public record MaidSelect(long requestId, int entityId, UUID maid, MaidAction action,
                             String model, String texture) implements Request {}
    public record MaidQuery(UUID maid) implements Request {}
    public record MaidTexture(long requestId, UUID maid, long revision, String texture) implements Request {}
    public record MaidAct(UUID maid, long revision, boolean setAction, String action, int ticks,
                          boolean locked, boolean hold) implements Request {
        public MaidAct(UUID maid, long revision, boolean setAction, String action, int ticks, boolean locked) {
            this(maid, revision, setAction, action, ticks, locked, false);
        }
    }
    public record MaidValues(UUID maid, long revision, Map<String, ?> values, boolean configuration) implements Request {
        public MaidValues(UUID maid, long revision, Map<String, ?> values) { this(maid, revision, values, false); }
    }
    public record MaidForm(UUID maid, long revision, FormInput form) implements Request {}
    public record MaidEvent(UUID maid, long revision, float[] arguments) implements Request {}

    /** Requests the caller's previously accepted appearance, identified by its confirmed digest. */
    public record Restore(long intent, String model, String hash) implements Request {}
    public record Offer(long intent, String label, String sha256, int packedBytes, int unpackedBytes,
                        String texture) implements Request {}
    public record UploadPart(long intent, int offset, byte[] bytes) implements Request {}
    public record Pull(long id, UUID target, long revision, long inspectionId, boolean maid) implements Request {
        public Pull(long id, UUID target, long revision) { this(id, target, revision, 0, false); }
        public Pull(long id, UUID target, long revision, long inspectionId) { this(id, target, revision, inspectionId, false); }
    }
    public record PullAck(long id, int offset) implements Request {}
    public record CancelPull(long id) implements Request {}
    public record Cosmetics(long intent, long revision, String texture, boolean setAction, String action,
                            int actionTicks, Map<String, ?> values, boolean hold, boolean configuration) implements Request {
        public Cosmetics(long intent, long revision, String texture, boolean setAction, String action,
                         int actionTicks, Map<String, ?> values) {
            this(intent, revision, texture, setAction, action, actionTicks, values, false, false);
        }
    }
    public record RunModelEvent(long intent, long revision, float[] arguments) implements Request {}
    public record RunFormAction(long intent, long revision, FormInput form) implements Request {}

    /** Identifies an authored control. Its model determines the meaning of the finite input. */
    public record FormInput(String buttonId, int index, float input) {
        public FormInput {
            if (!LookPackage.validFormId(buttonId) || index < 0 || index >= LookPackage.MAX_FORMS_PER_BUTTON
                    || !Float.isFinite(input) || Math.abs(input) > LookPackage.MAX_FORM_INPUT) {
                throw new IllegalArgumentException("Invalid model form input");
            }
        }
    }
    public record Manager(long requestId, int page) implements Request {}
    public record ChangeLimits(long requestId, int page, Limits expected, Limits limits,
                               Mode expectedMode, Mode defaultMode, Mode expectedMaidMode, Mode defaultMaidMode,
                               int expectedPublicLookExpiryDays, int publicLookExpiryDays,
                               int expectedMaidDeathLookExpiryDays, int maidDeathLookExpiryDays) implements Request {}
    public record Revoke(long requestId, int page, UUID owner, long revision) implements Request {}
    /** A null target closes the matching inspection. */
    public record Inspect(long requestId, UUID target, long revision) implements Request {}

    public sealed interface Reply permits Policy, Appearance, Gone, UploadPermit, UploadResult, PullPart,
            PullFailed, ManagerPage, AppearanceState, ModelEvent, FormAction, Inspection,
            MaidAppearance, MaidGone, UploadReady, MaidState, MaidFormApplied, MaidEventApplied {}
    public record Policy(UUID serverScope, Limits limits, String defaultModel, String defaultTexture,
                         boolean operator, Mode defaultMode, boolean maidModels, Mode defaultMaidMode) implements Reply {}
    public record Appearance(UUID player, long revision, long intent, Mode mode, Kind kind,
                             String model, String texture, String sha256, int packedBytes, int unpackedBytes,
                             String action, long actionStart, long actionEnd, Map<String, ?> values,
                             boolean actionHold, boolean actionResumed) implements Reply {
        public Appearance(UUID player, long revision, long intent, Mode mode, Kind kind,
                          String model, String texture, String sha256, int packedBytes, int unpackedBytes,
                          String action, long actionStart, long actionEnd, Map<String, ?> values) {
            this(player, revision, intent, mode, kind, model, texture, sha256, packedBytes, unpackedBytes,
                    action, actionStart, actionEnd, values, false, false);
        }
    }
    public record Gone(UUID player, long revision) implements Reply {}
    public record Playback(String action, long start, long end, boolean locked, Map<String, ?> values,
                           boolean hold, boolean resumed) {
        public static final Playback EMPTY = new Playback("", 0, 0, false, Map.of());
        public Playback(String action, long start, long end, boolean locked, Map<String, ?> values) {
            this(action, start, end, locked, values, false, false);
        }
        public boolean playing(long clock) { return !action.isEmpty() && (end == -1 || clock < end); }
        public boolean held(long clock) { return !action.isEmpty() && hold && end != -1 && end > start && clock >= end; }
        public Playback withoutAction() { return new Playback("", 0, 0, locked, values); }
        public Playback withValues(Map<String, ?> values) { return new Playback(action, start, end, locked, values, hold, resumed); }
    }

    /** Only a public mode carries a body. An empty digest references the server catalog. */
    public record MaidAppearance(UUID maid, int entityId, long revision, String model, String texture,
                                 String sha256, int packedBytes, int unpackedBytes, Mode mode,
                                 Playback playback) implements Reply {
        /** An authoritative empty appearance clears the v17 editor as well as the world binding. */
        public MaidAppearance withoutBody() {
            return new MaidAppearance(maid, entityId, revision, "", "", "", 0, 0, mode, Playback.EMPTY);
        }
    }
    public record MaidState(UUID maid, long revision, Playback playback) implements Reply {}
    public record MaidFormApplied(UUID maid, long revision, FormInput form) implements Reply {}
    public record MaidEventApplied(UUID maid, long revision, float[] arguments, boolean capture) implements Reply {
        public MaidEventApplied(UUID maid, long revision, float[] arguments) { this(maid, revision, arguments, false); }
    }
    public record MaidGone(UUID maid, long revision) implements Reply {}
    /** Positive for the player's own look, negative for a maid selection. */
    public record UploadReady(long intent) implements Reply {}
    public record UploadPermit(long intent, int offset, int window) implements Reply {}
    public record UploadResult(long intent, boolean ok, String status) implements Reply {}
    public record PullPart(long id, int offset, byte[] bytes) implements Reply {}
    public record PullFailed(long id, String status) implements Reply {}
    public record Row(UUID player, String name, long revision, Kind kind, String model, int bytes, boolean online) {}
    public record ManagerPage(long requestId, int page, boolean more, Limits limits, Mode defaultMode, Mode defaultMaidMode,
                              int publicLookExpiryDays, int maidDeathLookExpiryDays, String status, List<Row> rows) implements Reply {}
    /** A scoped view of one player's effective appearance, kept outside the world render state. */
    public record Inspection(long requestId, Appearance look, String status) implements Reply {}
    /** Values replace the previous snapshot. When setAction is false, the prior action and flags remain. */
    public record AppearanceState(UUID player, long revision, String texture, boolean setAction, String action,
                                  long actionStart, long actionEnd, Map<String, ?> values,
                                  boolean actionHold, boolean actionResumed) implements Reply {
        public AppearanceState(UUID player, long revision, String texture, boolean setAction, String action,
                               long actionStart, long actionEnd, Map<String, ?> values) {
            this(player, revision, texture, setAction, action, actionStart, actionEnd, values, false, false);
        }
    }
    public record ModelEvent(UUID owner, long revision, float[] arguments) implements Reply {}
    public record FormAction(UUID owner, long revision, FormInput form) implements Reply {}

    public record ToServer(Request message) implements CustomPacketPayload {
        public static final Type<ToServer> TYPE = new Type<>(Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "appearance_v" + VERSION + "_c2s"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ToServer> CODEC = StreamCodec.of(
                (buf, payload) -> writeRequest(buf, payload.message), buf -> new ToServer(readRequest(buf)));
        @Override public Type<ToServer> type() { return TYPE; }
    }

    /** Release v19 wire channel retained for older clients and servers. */
    public record V19ToServer(Request message) implements CustomPacketPayload {
        public static final Type<V19ToServer> TYPE = new Type<>(Identifier.fromNamespaceAndPath(
                OpenYsmShowcase.MOD_ID, "appearance_v" + V19_VERSION + "_c2s"));
        public static final StreamCodec<RegistryFriendlyByteBuf, V19ToServer> CODEC = StreamCodec.of(
                (buf, payload) -> writeRequest(buf, payload.message), buf -> new V19ToServer(readRequest(buf)));
        @Override public Type<V19ToServer> type() { return TYPE; }
    }

    /** Release v17 wire channel. Its record schema is intentionally frozen at v17. */
    public record V17ToServer(Request message) implements CustomPacketPayload {
        public static final Type<V17ToServer> TYPE = new Type<>(Identifier.fromNamespaceAndPath(
                OpenYsmShowcase.MOD_ID, "appearance_v" + V17_VERSION + "_c2s"));
        public static final StreamCodec<RegistryFriendlyByteBuf, V17ToServer> CODEC = StreamCodec.of(
                (buf, payload) -> writeRequest(buf, payload.message), buf -> new V17ToServer(readRequest(buf)));
        @Override public Type<V17ToServer> type() { return TYPE; }
    }

    // Optional S2C capability, not a new tag in the frozen v17/v19/v20 reply stream.
    // Clients see both Carpet players and humans as RemotePlayer. Only the server identifies a bot.
    public enum BotPanel { TRACK, REMOVE, SKIN, ACTION, INVENTORY }

    public record BotTarget(UUID uuid, int entityId, BotPanel panel, boolean editable, int containerId)
            implements CustomPacketPayload {
        public static final Type<BotTarget> TYPE = new Type<>(Identifier.fromNamespaceAndPath(
                OpenYsmShowcase.MOD_ID, "carpet_target_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BotTarget> CODEC = StreamCodec.of((buf, target) -> {
            buf.writeUUID(target.uuid);
            buf.writeVarInt(target.entityId);
            buf.writeEnum(target.panel);
            buf.writeBoolean(target.editable);
            buf.writeVarInt(target.containerId);
        }, buf -> new BotTarget(buf.readUUID(), buf.readVarInt(), buf.readEnum(BotPanel.class),
                buf.readBoolean(), buf.readVarInt()));
        @Override public Type<BotTarget> type() { return TYPE; }
    }

    // Optional extension. Never append to a Policy, ManagerPage or ChangeLimits on a frozen channel.
    public record BotPolicy(Mode mode) implements CustomPacketPayload {
        public static final Type<BotPolicy> TYPE = new Type<>(Identifier.fromNamespaceAndPath(
                OpenYsmShowcase.MOD_ID, "carpet_policy_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BotPolicy> CODEC = StreamCodec.of(
                (buf, policy) -> buf.writeEnum(policy.mode), buf -> {
                    var policy = new BotPolicy(buf.readEnum(Mode.class));
                    exact(buf);
                    return policy;
                });
        @Override public Type<BotPolicy> type() { return TYPE; }
    }

    public record BotSettings(Mode expected, Mode mode, ChangeLimits change) implements CustomPacketPayload {
        public static final Type<BotSettings> TYPE = new Type<>(Identifier.fromNamespaceAndPath(
                OpenYsmShowcase.MOD_ID, "carpet_settings_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BotSettings> CODEC = StreamCodec.of((buf, settings) -> {
            buf.writeEnum(settings.expected);
            buf.writeEnum(settings.mode);
            writeRequest(buf, settings.change);
        }, buf -> {
            Mode expected = buf.readEnum(Mode.class), mode = buf.readEnum(Mode.class);
            if (!(readRequest(buf) instanceof ChangeLimits change)) throw new IllegalArgumentException("Expected settings");
            return new BotSettings(expected, mode, change);
        });
        @Override public Type<BotSettings> type() { return TYPE; }
    }

    public record ToClient(Reply message) implements CustomPacketPayload {
        public static final Type<ToClient> TYPE = new Type<>(Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "appearance_v" + VERSION + "_s2c"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ToClient> CODEC = StreamCodec.of(
                (buf, payload) -> writeReply(buf, payload.message), buf -> new ToClient(readReply(buf)));
        @Override public Type<ToClient> type() { return TYPE; }
    }

    /** Release v19 reply channel retained for older clients and servers. */
    public record V19ToClient(Reply message) implements CustomPacketPayload {
        public static final Type<V19ToClient> TYPE = new Type<>(Identifier.fromNamespaceAndPath(
                OpenYsmShowcase.MOD_ID, "appearance_v" + V19_VERSION + "_s2c"));
        public static final StreamCodec<RegistryFriendlyByteBuf, V19ToClient> CODEC = StreamCodec.of(
                (buf, payload) -> writeReply(buf, payload.message), buf -> new V19ToClient(readReply(buf)));
        @Override public Type<V19ToClient> type() { return TYPE; }
    }

    /** Release v17 wire channel. Its reply schema is intentionally frozen at v17. */
    public record V17ToClient(Reply message) implements CustomPacketPayload {
        public static final Type<V17ToClient> TYPE = new Type<>(Identifier.fromNamespaceAndPath(
                OpenYsmShowcase.MOD_ID, "appearance_v" + V17_VERSION + "_s2c"));
        public static final StreamCodec<RegistryFriendlyByteBuf, V17ToClient> CODEC = StreamCodec.of(
                (buf, payload) -> writeReply(buf, payload.message), buf -> new V17ToClient(readReply(buf)));
        @Override public Type<V17ToClient> type() { return TYPE; }
    }

    private static void writeRequest(FriendlyByteBuf b, Request request) {
        switch (request) {
            case Hello m -> { b.writeByte(0); b.writeBoolean(m.localOnly); b.writeBoolean(m.maidModels); }
            case Select m -> {
                b.writeByte(1); b.writeVarLong(m.intent); b.writeEnum(m.mode); text(b, m.directory); text(b, m.texture);
                b.writeBoolean(m.prepareUpload);
            }
            case Offer m -> {
                b.writeByte(2); b.writeVarLong(m.intent); text(b, m.label); hash(b, m.sha256);
                b.writeVarInt(m.packedBytes); b.writeVarInt(m.unpackedBytes); text(b, m.texture);
            }
            case UploadPart m -> { b.writeByte(3); part(b, m.intent, m.offset, m.bytes); }
            case Pull m -> {
                b.writeByte(4); b.writeVarLong(m.id); b.writeUUID(m.target); b.writeVarLong(m.revision);
                b.writeVarLong(m.inspectionId); b.writeBoolean(m.maid);
            }
            case PullAck m -> { b.writeByte(5); b.writeVarLong(m.id); b.writeVarInt(m.offset); }
            case CancelPull m -> { b.writeByte(6); b.writeVarLong(m.id); }
            case Cosmetics m -> {
                b.writeByte(7); b.writeVarLong(m.intent); b.writeVarLong(m.revision); text(b, m.texture);
                b.writeBoolean(m.setAction);
                checkRequestedAction(m.setAction, m.action, m.actionTicks, m.hold);
                if (m.setAction) { text(b, m.action); b.writeVarInt(m.actionTicks); }
                values(b, m.values); b.writeBoolean(m.hold); b.writeBoolean(m.configuration);
            }
            case Manager m -> { b.writeByte(8); b.writeVarLong(m.requestId); b.writeVarInt(m.page); }
            case ChangeLimits m -> {
                b.writeByte(9); b.writeVarLong(m.requestId); b.writeVarInt(m.page); limits(b, m.expected); limits(b, m.limits);
                b.writeEnum(m.expectedMode); b.writeEnum(m.defaultMode);
                b.writeEnum(m.expectedMaidMode); b.writeEnum(m.defaultMaidMode);
                b.writeVarInt(m.expectedPublicLookExpiryDays); b.writeVarInt(m.publicLookExpiryDays);
                b.writeVarInt(m.expectedMaidDeathLookExpiryDays); b.writeVarInt(m.maidDeathLookExpiryDays);
            }
            case Revoke m -> {
                b.writeByte(10); b.writeVarLong(m.requestId); b.writeVarInt(m.page); b.writeUUID(m.owner); b.writeVarLong(m.revision);
            }
            case RunModelEvent m -> {
                b.writeByte(11); b.writeVarLong(m.intent); b.writeVarLong(m.revision); arguments(b, m.arguments);
            }
            case RunFormAction m -> {
                b.writeByte(12); b.writeVarLong(m.intent); b.writeVarLong(m.revision); form(b, m.form);
            }
            case Inspect m -> {
                b.writeByte(13); b.writeVarLong(m.requestId); b.writeBoolean(m.target != null);
                if (m.target != null) { b.writeUUID(m.target); b.writeVarLong(m.revision); }
            }
            case Restore m -> {
                b.writeByte(14); b.writeVarLong(m.intent); text(b, m.model);
                b.writeBoolean(!m.hash.isEmpty());
                if (!m.hash.isEmpty()) hash(b, m.hash);
            }
            case MaidSelect m -> {
                b.writeByte(15); b.writeVarLong(m.requestId); b.writeVarInt(m.entityId); b.writeUUID(m.maid);
                b.writeEnum(m.action); text(b, m.model); text(b, m.texture);
            }
            case MaidAct m -> {
                b.writeByte(16); b.writeUUID(m.maid); b.writeVarLong(m.revision);
                b.writeBoolean(m.locked); b.writeBoolean(m.setAction);
                checkRequestedAction(m.setAction, m.action, m.ticks, m.hold);
                if (m.setAction) { text(b, m.action); b.writeVarInt(m.ticks); }
                b.writeBoolean(m.hold);
            }
            case MaidValues m -> {
                b.writeByte(17); b.writeUUID(m.maid); b.writeVarLong(m.revision); values(b, m.values); b.writeBoolean(m.configuration);
            }
            case MaidForm m -> {
                b.writeByte(18); b.writeUUID(m.maid); b.writeVarLong(m.revision); form(b, m.form);
            }
            case MaidEvent m -> {
                b.writeByte(19); b.writeUUID(m.maid); b.writeVarLong(m.revision); arguments(b, m.arguments);
            }
            case MaidQuery m -> { b.writeByte(21); b.writeUUID(m.maid); }
            case MaidTexture m -> {
                b.writeByte(20); b.writeVarLong(m.requestId); b.writeUUID(m.maid); b.writeVarLong(m.revision);
                text(b, m.texture);
            }
        }
    }

    private static Request readRequest(FriendlyByteBuf b) {
        Request result = switch (b.readUnsignedByte()) {
            case 0 -> new Hello(b.readBoolean(), b.readBoolean());
            case 1 -> new Select(b.readVarLong(), b.readEnum(Mode.class), text(b), text(b), b.readBoolean());
            case 2 -> new Offer(b.readVarLong(), text(b), hash(b), b.readVarInt(), b.readVarInt(), text(b));
            case 3 -> new UploadPart(b.readVarLong(), b.readVarInt(), b.readByteArray(CHUNK_BYTES));
            case 4 -> new Pull(b.readVarLong(), b.readUUID(), b.readVarLong(), b.readVarLong(), b.readBoolean());
            case 5 -> new PullAck(b.readVarLong(), b.readVarInt());
            case 6 -> new CancelPull(b.readVarLong());
            case 7 -> readCosmetics(b);
            case 8 -> new Manager(b.readVarLong(), b.readVarInt());
            case 9 -> new ChangeLimits(b.readVarLong(), b.readVarInt(), limits(b), limits(b),
                    b.readEnum(Mode.class), b.readEnum(Mode.class), b.readEnum(Mode.class), b.readEnum(Mode.class),
                    b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt());
            case 10 -> new Revoke(b.readVarLong(), b.readVarInt(), b.readUUID(), b.readVarLong());
            case 11 -> new RunModelEvent(b.readVarLong(), b.readVarLong(), arguments(b));
            case 12 -> new RunFormAction(b.readVarLong(), b.readVarLong(), form(b));
            case 13 -> readInspect(b);
            case 14 -> new Restore(b.readVarLong(), text(b), b.readBoolean() ? hash(b) : "");
            case 15 -> new MaidSelect(b.readVarLong(), b.readVarInt(), b.readUUID(), b.readEnum(MaidAction.class), text(b), text(b));
            case 16 -> readMaidAct(b);
            case 17 -> new MaidValues(b.readUUID(), b.readVarLong(), values(b), b.readBoolean());
            case 18 -> new MaidForm(b.readUUID(), b.readVarLong(), form(b));
            case 19 -> new MaidEvent(b.readUUID(), b.readVarLong(), arguments(b));
            case 20 -> new MaidTexture(b.readVarLong(), b.readUUID(), b.readVarLong(), text(b));
            case 21 -> new MaidQuery(b.readUUID());
            default -> throw new IllegalArgumentException("Unknown showcase request");
        };
        exact(b);
        return result;
    }

    public static boolean validPublicLookExpiry(int days) {
        return days >= 0 && days <= MAX_PUBLIC_LOOK_EXPIRY_DAYS;
    }

    public static boolean validMaidDeathLookExpiry(int days) {
        return days >= 0 && days <= MAX_MAID_DEATH_LOOK_EXPIRY_DAYS;
    }

    private static MaidAct readMaidAct(FriendlyByteBuf b) {
        UUID maid = b.readUUID();
        long revision = b.readVarLong();
        boolean locked = b.readBoolean();
        boolean setAction = b.readBoolean();
        String action = setAction ? text(b) : "";
        int ticks = setAction ? b.readVarInt() : 0;
        boolean hold = b.readBoolean();
        checkRequestedAction(setAction, action, ticks, hold);
        return new MaidAct(maid, revision, setAction, action, ticks, locked, hold);
    }

    private static void writeReply(FriendlyByteBuf b, Reply reply) {
        switch (reply) {
            case Policy m -> {
                b.writeByte(0); b.writeUUID(m.serverScope); limits(b, m.limits);
                text(b, m.defaultModel); text(b, m.defaultTexture); b.writeBoolean(m.operator); b.writeEnum(m.defaultMode);
                b.writeBoolean(m.maidModels); b.writeEnum(m.defaultMaidMode);
            }
            case Appearance m -> { b.writeByte(1); writeAppearance(b, m); }
            case Gone m -> { b.writeByte(2); b.writeUUID(m.player); b.writeVarLong(m.revision); }
            case UploadPermit m -> {
                b.writeByte(3); b.writeVarLong(m.intent); b.writeVarInt(m.offset); b.writeVarInt(m.window);
            }
            case UploadResult m -> { b.writeByte(4); b.writeVarLong(m.intent); b.writeBoolean(m.ok); text(b, m.status); }
            case PullPart m -> { b.writeByte(5); part(b, m.id, m.offset, m.bytes); }
            case PullFailed m -> { b.writeByte(6); b.writeVarLong(m.id); text(b, m.status); }
            case ManagerPage m -> {
                b.writeByte(7); b.writeVarLong(m.requestId); b.writeVarInt(m.page); b.writeBoolean(m.more);
                limits(b, m.limits); b.writeEnum(m.defaultMode); b.writeEnum(m.defaultMaidMode);
                b.writeVarInt(m.publicLookExpiryDays); b.writeVarInt(m.maidDeathLookExpiryDays); text(b, m.status);
                b.writeVarInt(m.rows.size());
                for (Row row : m.rows) {
                    b.writeUUID(row.player); text(b, row.name); b.writeVarLong(row.revision); b.writeEnum(row.kind);
                    text(b, row.model); b.writeVarInt(row.bytes); b.writeBoolean(row.online);
                }
            }
            case AppearanceState m -> {
                b.writeByte(8); b.writeUUID(m.player); b.writeVarLong(m.revision); text(b, m.texture);
                boolean startsAction = m.setAction && !m.action.isEmpty();
                int flags = startsAction ? 2 | actionFlags(m.actionHold, m.actionResumed) : m.setAction ? 1 : 0;
                b.writeByte(flags);
                if (startsAction) writeAction(b, m.action, m.actionStart, m.actionEnd, flags);
                values(b, m.values);
            }
            case ModelEvent m -> {
                b.writeByte(9); b.writeUUID(m.owner); b.writeVarLong(m.revision); arguments(b, m.arguments);
            }
            case FormAction m -> {
                b.writeByte(10); b.writeUUID(m.owner); b.writeVarLong(m.revision); form(b, m.form);
            }
            case Inspection m -> {
                b.writeByte(11); b.writeVarLong(m.requestId); text(b, m.status); b.writeBoolean(m.look != null);
                if (m.look != null) writeAppearance(b, m.look);
            }
            case MaidAppearance m -> {
                b.writeByte(12); b.writeUUID(m.maid); b.writeVarInt(m.entityId); b.writeVarLong(m.revision);
                b.writeEnum(m.mode); text(b, m.model); text(b, m.texture);
                b.writeBoolean(!m.sha256.isEmpty());
                if (!m.sha256.isEmpty()) {
                    hash(b, m.sha256); b.writeVarInt(m.packedBytes); b.writeVarInt(m.unpackedBytes);
                }
                if (m.mode == Mode.PUBLIC && !m.model.isEmpty()) writePlayback(b, m.playback);
            }
            case MaidGone m -> { b.writeByte(13); b.writeUUID(m.maid); b.writeVarLong(m.revision); }
            case UploadReady m -> { b.writeByte(14); b.writeVarLong(m.intent); }
            case MaidState m -> {
                b.writeByte(15); b.writeUUID(m.maid); b.writeVarLong(m.revision); writePlayback(b, m.playback);
            }
            case MaidFormApplied m -> {
                b.writeByte(16); b.writeUUID(m.maid); b.writeVarLong(m.revision); form(b, m.form);
            }
            case MaidEventApplied m -> {
                b.writeByte(17); b.writeUUID(m.maid); b.writeVarLong(m.revision); arguments(b, m.arguments); b.writeBoolean(m.capture);
            }
        }
    }

    private static Reply readReply(FriendlyByteBuf b) {
        Reply result = switch (b.readUnsignedByte()) {
            case 0 -> new Policy(b.readUUID(), limits(b), text(b), text(b), b.readBoolean(), b.readEnum(Mode.class), b.readBoolean(), b.readEnum(Mode.class));
            case 1 -> readAppearance(b);
            case 2 -> new Gone(b.readUUID(), b.readVarLong());
            case 3 -> new UploadPermit(b.readVarLong(), b.readVarInt(), b.readVarInt());
            case 4 -> new UploadResult(b.readVarLong(), b.readBoolean(), text(b));
            case 5 -> new PullPart(b.readVarLong(), b.readVarInt(), b.readByteArray(CHUNK_BYTES));
            case 6 -> new PullFailed(b.readVarLong(), text(b));
            case 7 -> readPage(b);
            case 8 -> readAppearanceState(b);
            case 9 -> new ModelEvent(b.readUUID(), b.readVarLong(), arguments(b));
            case 10 -> new FormAction(b.readUUID(), b.readVarLong(), form(b));
            case 11 -> readInspection(b);
            case 12 -> readMaidAppearance(b);
            case 13 -> new MaidGone(b.readUUID(), b.readVarLong());
            case 14 -> new UploadReady(b.readVarLong());
            case 15 -> new MaidState(b.readUUID(), b.readVarLong(), readPlayback(b));
            case 16 -> new MaidFormApplied(b.readUUID(), b.readVarLong(), form(b));
            case 17 -> new MaidEventApplied(b.readUUID(), b.readVarLong(), arguments(b), b.readBoolean());
            default -> throw new IllegalArgumentException("Unknown showcase reply");
        };
        exact(b);
        return result;
    }

    private static MaidAppearance readMaidAppearance(FriendlyByteBuf b) {
        UUID maid = b.readUUID();
        int entityId = b.readVarInt();
        long revision = b.readVarLong();
        Mode mode = b.readEnum(Mode.class);
        String model = text(b);
        String texture = text(b);
        boolean custom = b.readBoolean();
        String digest = custom ? hash(b) : "";
        int packed = custom ? b.readVarInt() : 0;
        int unpacked = custom ? b.readVarInt() : 0;
        Playback playback = mode == Mode.PUBLIC && !model.isEmpty() ? readPlayback(b) : Playback.EMPTY;
        return new MaidAppearance(maid, entityId, revision, model, texture, digest, packed, unpacked, mode, playback);
    }

    private static void writePlayback(FriendlyByteBuf b, Playback state) {
        boolean active = !state.action.isEmpty();
        int flags = active ? 2 | actionFlags(state.hold, state.resumed) : 0;
        b.writeByte((state.locked ? 1 : 0) | flags);
        if (active) writeAction(b, state.action, state.start, state.end, flags);
        values(b, state.values);
    }

    private static Playback readPlayback(FriendlyByteBuf b) {
        int flags = b.readUnsignedByte();
        if (flags > 15 || (flags & 2) == 0 && actionFlagsSet(flags)) {
            throw new IllegalArgumentException("Invalid maid playback flags");
        }
        Action action = (flags & 2) == 0 ? Action.NONE : readAction(b, flags);
        return new Playback(action.name, action.start, action.end, (flags & 1) != 0, values(b),
                (flags & HOLD_FLAG) != 0, (flags & RESUMED_FLAG) != 0);
    }

    private static Cosmetics readCosmetics(FriendlyByteBuf b) {
        long intent = b.readVarLong();
        long revision = b.readVarLong();
        String texture = text(b);
        boolean setAction = b.readBoolean();
        String action = setAction ? text(b) : "";
        int ticks = setAction ? b.readVarInt() : 0;
        Map<String, ?> values = values(b);
        boolean hold = b.readBoolean();
        checkRequestedAction(setAction, action, ticks, hold);
        return new Cosmetics(intent, revision, texture, setAction, action, ticks, values, hold, b.readBoolean());
    }

    private static Inspect readInspect(FriendlyByteBuf b) {
        long requestId = b.readVarLong();
        return b.readBoolean() ? new Inspect(requestId, b.readUUID(), b.readVarLong()) : new Inspect(requestId, null, 0);
    }

    private static Inspection readInspection(FriendlyByteBuf b) {
        long requestId = b.readVarLong();
        String status = text(b);
        return new Inspection(requestId, b.readBoolean() ? readAppearance(b) : null, status);
    }

    private static void writeAppearance(FriendlyByteBuf b, Appearance m) {
        b.writeUUID(m.player); b.writeVarLong(m.revision); b.writeVarLong(m.intent);
        boolean active = !m.action.isEmpty();
        int actionFlags = active ? actionFlags(m.actionHold, m.actionResumed) : 0;
        b.writeByte(m.mode.ordinal() | (m.kind.ordinal() << 2)
                | (active ? ACTION_FLAG : 0) | (actionFlags << APPEARANCE_ACTION_SHIFT));
        text(b, m.model); text(b, m.texture);
        if (m.kind == Kind.CUSTOM) {
            hash(b, m.sha256); b.writeVarInt(m.packedBytes); b.writeVarInt(m.unpackedBytes);
        }
        if (active) writeAction(b, m.action, m.actionStart, m.actionEnd, actionFlags);
        values(b, m.values);
    }

    private static Appearance readAppearance(FriendlyByteBuf b) {
        UUID player = b.readUUID();
        long revision = b.readVarLong();
        long intent = b.readVarLong();
        int flags = b.readUnsignedByte();
        int mode = flags & 3;
        int kind = (flags >>> 2) & 7;
        boolean active = (flags & ACTION_FLAG) != 0;
        int actionFlags = flags >>> APPEARANCE_ACTION_SHIFT;
        if (mode >= MODES.length || kind >= KINDS.length || !active && actionFlagsSet(actionFlags)) {
            throw new IllegalArgumentException("Invalid showcase appearance flags");
        }
        String model = text(b);
        String texture = text(b);
        boolean custom = KINDS[kind] == Kind.CUSTOM;
        String digest = custom ? hash(b) : "";
        int packed = custom ? b.readVarInt() : 0;
        int unpacked = custom ? b.readVarInt() : 0;
        Action action = active ? readAction(b, actionFlags) : Action.NONE;
        return new Appearance(player, revision, intent, MODES[mode], KINDS[kind], model, texture, digest,
                packed, unpacked, action.name, action.start, action.end, values(b),
                (actionFlags & HOLD_FLAG) != 0, (actionFlags & RESUMED_FLAG) != 0);
    }

    private static AppearanceState readAppearanceState(FriendlyByteBuf b) {
        UUID player = b.readUUID();
        long revision = b.readVarLong();
        String texture = text(b);
        int flags = b.readUnsignedByte();
        int operation = flags & 3;
        if (flags > 15 || operation > 2 || operation != 2 && actionFlagsSet(flags)) {
            throw new IllegalArgumentException("Invalid showcase action operation");
        }
        Action action = operation == 2 ? readAction(b, flags) : Action.NONE;
        return new AppearanceState(player, revision, texture, operation != 0, action.name, action.start, action.end,
                values(b), (flags & HOLD_FLAG) != 0, (flags & RESUMED_FLAG) != 0);
    }

    private record Action(String name, long start, long end) {
        private static final Action NONE = new Action("", 0, 0);
    }

    private static int actionFlags(boolean hold, boolean resumed) {
        return (hold ? HOLD_FLAG : 0) | (resumed ? RESUMED_FLAG : 0);
    }

    private static boolean actionFlagsSet(int flags) {
        return (flags & (HOLD_FLAG | RESUMED_FLAG)) != 0;
    }

    private static void checkRequestedAction(boolean setAction, String action, int duration, boolean hold) {
        if (setAction && (duration < 0 || duration > MAX_ACTION_TICKS)
                || hold && (!setAction || action.isBlank() || duration == 0)) {
            throw new IllegalArgumentException("Invalid requested showcase action");
        }
    }

    private static void checkAction(String name, long start, long duration, int flags) {
        // A resumed phase may be reanchored before tick zero after a world-clock rollback.
        long minStart = (flags & RESUMED_FLAG) != 0 ? -MAX_ACTION_TICKS : 0;
        if (name.isEmpty() || start < minStart || duration < 0 || duration > MAX_ACTION_TICKS
                || start > Long.MAX_VALUE - duration || duration > 0 && start + duration < 0
                || (flags & HOLD_FLAG) != 0 && (name.isBlank() || duration == 0)) {
            throw new IllegalArgumentException("Invalid showcase action");
        }
    }

    private static Action readAction(FriendlyByteBuf b, int flags) {
        String name = text(b);
        long start = b.readVarLong();
        int duration = b.readVarInt();
        checkAction(name, start, duration, flags);
        return new Action(name, start, duration == 0 ? -1 : start + duration);
    }

    private static void writeAction(FriendlyByteBuf b, String name, long start, long end, int flags) {
        if (end != -1 && (end < 0 || end <= start)) throw new IllegalArgumentException("Invalid showcase action end");
        long duration = end == -1 ? 0 : Math.subtractExact(end, start);
        checkAction(name, start, duration, flags);
        text(b, name);
        b.writeVarLong(start);
        b.writeVarInt((int) duration);
    }

    private static void hash(FriendlyByteBuf b, String value) {
        if (value.length() != 64) throw new IllegalArgumentException("Invalid showcase digest length");
        b.writeBytes(SHA256_HEX.parseHex(value));
    }

    private static String hash(FriendlyByteBuf b) {
        byte[] bytes = new byte[32];
        b.readBytes(bytes);
        return SHA256_HEX.formatHex(bytes);
    }

    private static ManagerPage readPage(FriendlyByteBuf b) {
        long requestId = b.readVarLong();
        int page = b.readVarInt();
        boolean more = b.readBoolean();
        Limits limits = limits(b);
        Mode defaultMode = b.readEnum(Mode.class);
        Mode defaultMaidMode = b.readEnum(Mode.class);
        int publicLookExpiryDays = b.readVarInt();
        if (!validPublicLookExpiry(publicLookExpiryDays)) throw new IllegalArgumentException("Invalid public look expiry");
        int maidDeathLookExpiryDays = b.readVarInt();
        if (!validMaidDeathLookExpiry(maidDeathLookExpiryDays)) throw new IllegalArgumentException("Invalid maid death look expiry");
        String status = text(b);
        int count = b.readVarInt();
        if (count < 0 || count > PAGE_ROWS) throw new IllegalArgumentException("Invalid management page length");
        List<Row> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rows.add(new Row(b.readUUID(), text(b), b.readVarLong(), b.readEnum(Kind.class),
                    text(b), b.readVarInt(), b.readBoolean()));
        }
        return new ManagerPage(requestId, page, more, limits, defaultMode, defaultMaidMode,
                publicLookExpiryDays, maidDeathLookExpiryDays, status, List.copyOf(rows));
    }

    private static void part(FriendlyByteBuf b, long id, int offset, byte[] bytes) {
        if (bytes.length == 0 || bytes.length > CHUNK_BYTES) throw new IllegalArgumentException("Invalid showcase chunk size");
        b.writeVarLong(id); b.writeVarInt(offset); b.writeByteArray(bytes);
    }

    private static String text(FriendlyByteBuf b) { return b.readUtf(128); }
    private static void text(FriendlyByteBuf b, String value) { b.writeUtf(value, 128); }

    private static void limits(FriendlyByteBuf b, Limits l) {
        b.writeBoolean(l.uploads());
        b.writeVarInt(l.maxUploadBytes());
        b.writeVarInt(l.uploadsGlobal());
        b.writeVarInt(l.uploadWindow());
        b.writeVarInt(l.pullsPerClient());
        b.writeVarInt(l.pullsGlobal());
        b.writeBoolean(l.persistActions());
    }
    private static Limits limits(FriendlyByteBuf b) {
        return new Limits(b.readBoolean(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readBoolean());
    }

    public static boolean validValueKey(String key) {
        if (key == null || key.length() > MAX_VALUE_KEY_LENGTH || !key.startsWith("v.") || key.equals("v.roaming")) {
            return false;
        }
        int prefixLength = key.startsWith(ROAMING_PREFIX) ? ROAMING_PREFIX.length() : 2;
        if (key.length() == prefixLength) return false;
        for (int i = prefixLength; i < key.length(); i++) {
            char c = key.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_')) {
                return false;
            }
        }
        return true;
    }

    public static boolean validStateValue(Object value) {
        if (value instanceof Number number) {
            double magnitude = number.doubleValue();
            return Double.isFinite(magnitude) && Math.abs(magnitude) <= MAX_VALUE_MAGNITUDE;
        }
        return value instanceof String literal && literal.length() <= MAX_VALUE_TEXT_LENGTH
                && literal.codePoints().allMatch(codePoint -> switch (Character.getType(codePoint)) {
                    case Character.CONTROL, Character.FORMAT, Character.SURROGATE,
                         Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> false;
                    default -> true;
                });
    }

    public static boolean validStateValue(String key, Object value) {
        return validValueKey(key) && validStateValue(value)
                && (!key.startsWith(ROAMING_PREFIX) || value instanceof Number);
    }

    private static void values(FriendlyByteBuf b, Map<String, ?> values) {
        if (values.size() > MAX_VALUES) throw new IllegalArgumentException("Too many showcase values");
        b.writeVarInt(values.size());
        for (var entry : values.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (!validStateValue(key, value)) throw new IllegalArgumentException("Invalid showcase value");
            b.writeUtf(key, MAX_VALUE_KEY_LENGTH);
            if (value instanceof Number number) {
                b.writeByte(0);
                b.writeFloat((float) number.doubleValue());
            } else {
                b.writeByte(1);
                b.writeUtf((String) value, MAX_VALUE_TEXT_LENGTH);
            }
        }
    }

    private static Map<String, ?> values(FriendlyByteBuf b) {
        int count = b.readVarInt();
        if (count < 0 || count > MAX_VALUES) throw new IllegalArgumentException("Too many showcase values");
        if (count == 0) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>(count);
        for (int i = 0; i < count; i++) {
            String key = b.readUtf(MAX_VALUE_KEY_LENGTH);
            Object value = switch (b.readUnsignedByte()) {
                case 0 -> b.readFloat();
                case 1 -> b.readUtf(MAX_VALUE_TEXT_LENGTH);
                default -> throw new IllegalArgumentException("Invalid showcase value tag");
            };
            if (!validStateValue(key, value) || result.putIfAbsent(key, value) != null) {
                throw new IllegalArgumentException("Invalid showcase value");
            }
        }
        return Collections.unmodifiableMap(result);
    }

    public static boolean validArguments(float[] values) {
        if (values == null || values.length > MAX_EVENT_ARGUMENTS) return false;
        for (float value : values) {
            if (!Float.isFinite(value)) return false;
        }
        return true;
    }

    private static void arguments(FriendlyByteBuf b, float[] values) {
        if (!validArguments(values)) throw new IllegalArgumentException("Invalid model event arguments");
        b.writeByte(values.length);
        for (float value : values) b.writeFloat(value);
    }

    private static float[] arguments(FriendlyByteBuf b) {
        int count = b.readUnsignedByte();
        if (count > MAX_EVENT_ARGUMENTS) throw new IllegalArgumentException("Too many model event arguments");
        float[] values = new float[count];
        for (int i = 0; i < count; i++) values[i] = b.readFloat();
        if (!validArguments(values)) throw new IllegalArgumentException("Invalid model event arguments");
        return values;
    }

    private static void form(FriendlyByteBuf b, FormInput form) {
        b.writeUtf(form.buttonId(), LookPackage.MAX_FORM_ID_BYTES);
        b.writeByte(form.index());
        b.writeFloat(form.input());
    }

    private static FormInput form(FriendlyByteBuf b) {
        return new FormInput(b.readUtf(LookPackage.MAX_FORM_ID_BYTES), b.readUnsignedByte(), b.readFloat());
    }

    private static void exact(FriendlyByteBuf b) {
        if (b.isReadable()) throw new IllegalArgumentException("Trailing showcase packet data");
    }
}
