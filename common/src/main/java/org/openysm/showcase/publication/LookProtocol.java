package org.openysm.showcase.publication;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.OpenYsmShowcase;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Versioned independently of Showcase’s directory transport and runtime package. */
public final class LookProtocol {
    public static final int VERSION = 2;
    public static final int CHUNK_BYTES = 24 * 1024;
    public static final int PULL_WINDOW = 8;
    public static final int MAX_PACKED = 32 * 1024 * 1024;
    public static final int MAX_UNPACKED = 64 * 1024 * 1024;
    public static final int MAX_ACTION_TICKS = 20 * 60 * 5;
    public static final int MAX_VALUES = 64;
    public static final int MAX_EVENT_ARGUMENTS = 16;
    public static final int PAGE_ROWS = 16;

    private LookProtocol() {}

    public enum Mode { VANILLA, LOCAL, PUBLIC }
    public enum Kind { VANILLA, DEFAULT, DIRECTORY, CUSTOM, FORCED_DIRECTORY, FORCED_VANILLA }

    public record Limits(boolean uploads, int maxPacked, int maxUnpacked, int uploadsGlobal,
                         int uploadWindow, int pullsPerClient, int pullsGlobal) {
        public boolean valid() {
            return maxPacked >= 64 * 1024 && maxPacked <= MAX_PACKED
                    && maxUnpacked >= maxPacked && maxUnpacked <= MAX_UNPACKED
                    && uploadsGlobal >= 1 && uploadsGlobal <= 32 && uploadWindow >= 1 && uploadWindow <= 8
                    && pullsPerClient >= 1 && pullsPerClient <= 8 && pullsGlobal >= 1 && pullsGlobal <= 64;
        }
    }

    public sealed interface Request permits Hello, Select, Offer, UploadPart, Pull, PullAck, CancelPull,
            Cosmetics, Manager, ChangeLimits, Revoke, RunModelEvent, RunFormAction {}
    public record Hello() implements Request {}
    public record Select(long intent, Mode mode, String directory, String texture) implements Request {}
    public record Offer(long intent, String label, String sha256, int packedBytes, int unpackedBytes,
                        String texture) implements Request {}
    public record UploadPart(long intent, int offset, byte[] bytes) implements Request {}
    public record Pull(long id, UUID target, long revision) implements Request {}
    public record PullAck(long id, int offset) implements Request {}
    public record CancelPull(long id) implements Request {}
    public record Cosmetics(long intent, long revision, String texture, boolean setAction, String action,
                            int actionTicks, Map<String, Float> values) implements Request {}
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
    public record ChangeLimits(long requestId, int page, Limits limits) implements Request {}
    public record Revoke(long requestId, int page, UUID owner, long revision) implements Request {}

    public sealed interface Reply permits Policy, Appearance, Gone, UploadPermit, UploadResult, PullPart,
            PullFailed, ManagerPage, AppearanceState, ModelEvent, FormAction {}
    public record Policy(UUID serverScope, Limits limits, String defaultModel, String defaultTexture,
                         boolean operator) implements Reply {}
    public record Appearance(UUID player, long revision, long intent, Mode mode, Kind kind,
                             String model, String texture, String sha256, int packedBytes, int unpackedBytes,
                             String action, long actionStart, long actionEnd, Map<String, Float> values) implements Reply {}
    public record Gone(UUID player, long revision) implements Reply {}
    public record UploadPermit(long intent, int offset, int window) implements Reply {}
    public record UploadResult(long intent, boolean ok, String status) implements Reply {}
    public record PullPart(long id, int offset, byte[] bytes) implements Reply {}
    public record PullFailed(long id, String status) implements Reply {}
    public record Row(UUID player, String name, long revision, Kind kind, String model, int bytes,
                      boolean pending) {}
    public record ManagerPage(long requestId, int page, boolean more, Limits limits, String status, List<Row> rows) implements Reply {}
    public record AppearanceState(UUID player, long revision, String texture, boolean setAction, String action,
                                  long actionStart, long actionEnd, Map<String, Float> values) implements Reply {}
    public record ModelEvent(UUID owner, long revision, float[] arguments) implements Reply {}
    public record FormAction(UUID owner, long revision, FormInput form) implements Reply {}

    public record ToServer(Request message) implements CustomPacketPayload {
        public static final Type<ToServer> TYPE = new Type<>(Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "appearance_v" + VERSION + "_c2s"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ToServer> CODEC = StreamCodec.of(
                (buf, payload) -> writeRequest(buf, payload.message), buf -> new ToServer(readRequest(buf)));
        @Override public Type<ToServer> type() { return TYPE; }
    }

    public record ToClient(Reply message) implements CustomPacketPayload {
        public static final Type<ToClient> TYPE = new Type<>(Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "appearance_v" + VERSION + "_s2c"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ToClient> CODEC = StreamCodec.of(
                (buf, payload) -> writeReply(buf, payload.message), buf -> new ToClient(readReply(buf)));
        @Override public Type<ToClient> type() { return TYPE; }
    }

    private static void writeRequest(FriendlyByteBuf b, Request request) {
        switch (request) {
            case Hello ignored -> b.writeByte(0);
            case Select m -> {
                b.writeByte(1); b.writeVarLong(m.intent); b.writeEnum(m.mode); text(b, m.directory); text(b, m.texture);
            }
            case Offer m -> {
                b.writeByte(2); b.writeVarLong(m.intent); text(b, m.label); b.writeUtf(m.sha256, 64);
                b.writeVarInt(m.packedBytes); b.writeVarInt(m.unpackedBytes); text(b, m.texture);
            }
            case UploadPart m -> { b.writeByte(3); part(b, m.intent, m.offset, m.bytes); }
            case Pull m -> {
                b.writeByte(4); b.writeVarLong(m.id); b.writeUUID(m.target); b.writeVarLong(m.revision);
            }
            case PullAck m -> { b.writeByte(5); b.writeVarLong(m.id); b.writeVarInt(m.offset); }
            case CancelPull m -> { b.writeByte(6); b.writeVarLong(m.id); }
            case Cosmetics m -> {
                b.writeByte(7); b.writeVarLong(m.intent); b.writeVarLong(m.revision); text(b, m.texture);
                b.writeBoolean(m.setAction); text(b, m.action); b.writeVarInt(m.actionTicks); values(b, m.values);
            }
            case Manager m -> { b.writeByte(8); b.writeVarLong(m.requestId); b.writeVarInt(m.page); }
            case ChangeLimits m -> { b.writeByte(9); b.writeVarLong(m.requestId); b.writeVarInt(m.page); limits(b, m.limits); }
            case Revoke m -> {
                b.writeByte(10); b.writeVarLong(m.requestId); b.writeVarInt(m.page); b.writeUUID(m.owner); b.writeVarLong(m.revision);
            }
            case RunModelEvent m -> {
                b.writeByte(11); b.writeVarLong(m.intent); b.writeVarLong(m.revision); arguments(b, m.arguments);
            }
            case RunFormAction m -> {
                b.writeByte(12); b.writeVarLong(m.intent); b.writeVarLong(m.revision); form(b, m.form);
            }
        }
    }

    private static Request readRequest(FriendlyByteBuf b) {
        Request result = switch (b.readUnsignedByte()) {
            case 0 -> new Hello();
            case 1 -> new Select(b.readVarLong(), b.readEnum(Mode.class), text(b), text(b));
            case 2 -> new Offer(b.readVarLong(), text(b), b.readUtf(64), b.readVarInt(), b.readVarInt(), text(b));
            case 3 -> new UploadPart(b.readVarLong(), b.readVarInt(), b.readByteArray(CHUNK_BYTES));
            case 4 -> new Pull(b.readVarLong(), b.readUUID(), b.readVarLong());
            case 5 -> new PullAck(b.readVarLong(), b.readVarInt());
            case 6 -> new CancelPull(b.readVarLong());
            case 7 -> new Cosmetics(b.readVarLong(), b.readVarLong(), text(b), b.readBoolean(), text(b), b.readVarInt(), values(b));
            case 8 -> new Manager(b.readVarLong(), b.readVarInt());
            case 9 -> new ChangeLimits(b.readVarLong(), b.readVarInt(), limits(b));
            case 10 -> new Revoke(b.readVarLong(), b.readVarInt(), b.readUUID(), b.readVarLong());
            case 11 -> new RunModelEvent(b.readVarLong(), b.readVarLong(), arguments(b));
            case 12 -> new RunFormAction(b.readVarLong(), b.readVarLong(), form(b));
            default -> throw new IllegalArgumentException("Unknown showcase request");
        };
        exact(b);
        return result;
    }

    private static void writeReply(FriendlyByteBuf b, Reply reply) {
        switch (reply) {
            case Policy m -> {
                b.writeByte(0); b.writeUUID(m.serverScope); limits(b, m.limits);
                text(b, m.defaultModel); text(b, m.defaultTexture); b.writeBoolean(m.operator);
            }
            case Appearance m -> {
                b.writeByte(1); b.writeUUID(m.player); b.writeVarLong(m.revision); b.writeVarLong(m.intent);
                b.writeEnum(m.mode); b.writeEnum(m.kind); text(b, m.model); text(b, m.texture);
                b.writeUtf(m.sha256, 64); b.writeVarInt(m.packedBytes); b.writeVarInt(m.unpackedBytes);
                text(b, m.action); b.writeVarLong(m.actionStart); b.writeVarLong(m.actionEnd); values(b, m.values);
            }
            case Gone m -> { b.writeByte(2); b.writeUUID(m.player); b.writeVarLong(m.revision); }
            case UploadPermit m -> {
                b.writeByte(3); b.writeVarLong(m.intent); b.writeVarInt(m.offset); b.writeVarInt(m.window);
            }
            case UploadResult m -> { b.writeByte(4); b.writeVarLong(m.intent); b.writeBoolean(m.ok); text(b, m.status); }
            case PullPart m -> { b.writeByte(5); part(b, m.id, m.offset, m.bytes); }
            case PullFailed m -> { b.writeByte(6); b.writeVarLong(m.id); text(b, m.status); }
            case ManagerPage m -> {
                b.writeByte(7); b.writeVarLong(m.requestId); b.writeVarInt(m.page); b.writeBoolean(m.more); limits(b, m.limits); text(b, m.status);
                b.writeVarInt(m.rows.size());
                for (Row row : m.rows) {
                    b.writeUUID(row.player); text(b, row.name); b.writeVarLong(row.revision); b.writeEnum(row.kind);
                    text(b, row.model); b.writeVarInt(row.bytes); b.writeBoolean(row.pending);
                }
            }
            case AppearanceState m -> {
                b.writeByte(8); b.writeUUID(m.player); b.writeVarLong(m.revision); text(b, m.texture);
                b.writeBoolean(m.setAction); text(b, m.action); b.writeVarLong(m.actionStart); b.writeVarLong(m.actionEnd);
                values(b, m.values);
            }
            case ModelEvent m -> {
                b.writeByte(9); b.writeUUID(m.owner); b.writeVarLong(m.revision); arguments(b, m.arguments);
            }
            case FormAction m -> {
                b.writeByte(10); b.writeUUID(m.owner); b.writeVarLong(m.revision); form(b, m.form);
            }
        }
    }

    private static Reply readReply(FriendlyByteBuf b) {
        Reply result = switch (b.readUnsignedByte()) {
            case 0 -> new Policy(b.readUUID(), limits(b), text(b), text(b), b.readBoolean());
            case 1 -> new Appearance(b.readUUID(), b.readVarLong(), b.readVarLong(), b.readEnum(Mode.class),
                    b.readEnum(Kind.class), text(b), text(b), b.readUtf(64), b.readVarInt(), b.readVarInt(),
                    text(b), b.readVarLong(), b.readVarLong(), values(b));
            case 2 -> new Gone(b.readUUID(), b.readVarLong());
            case 3 -> new UploadPermit(b.readVarLong(), b.readVarInt(), b.readVarInt());
            case 4 -> new UploadResult(b.readVarLong(), b.readBoolean(), text(b));
            case 5 -> new PullPart(b.readVarLong(), b.readVarInt(), b.readByteArray(CHUNK_BYTES));
            case 6 -> new PullFailed(b.readVarLong(), text(b));
            case 7 -> readPage(b);
            case 8 -> new AppearanceState(b.readUUID(), b.readVarLong(), text(b), b.readBoolean(), text(b),
                    b.readVarLong(), b.readVarLong(), values(b));
            case 9 -> new ModelEvent(b.readUUID(), b.readVarLong(), arguments(b));
            case 10 -> new FormAction(b.readUUID(), b.readVarLong(), form(b));
            default -> throw new IllegalArgumentException("Unknown showcase reply");
        };
        exact(b);
        return result;
    }

    private static ManagerPage readPage(FriendlyByteBuf b) {
        long requestId = b.readVarLong();
        int page = b.readVarInt();
        boolean more = b.readBoolean();
        Limits limits = limits(b);
        String status = text(b);
        int count = b.readVarInt();
        if (count < 0 || count > PAGE_ROWS) throw new IllegalArgumentException("Invalid management page length");
        List<Row> rows = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            rows.add(new Row(b.readUUID(), text(b), b.readVarLong(), b.readEnum(Kind.class), text(b), b.readVarInt(), b.readBoolean()));
        }
        return new ManagerPage(requestId, page, more, limits, status, List.copyOf(rows));
    }

    private static void part(FriendlyByteBuf b, long id, int offset, byte[] bytes) {
        if (bytes.length == 0 || bytes.length > CHUNK_BYTES) throw new IllegalArgumentException("Invalid showcase chunk size");
        b.writeVarLong(id); b.writeVarInt(offset); b.writeByteArray(bytes);
    }

    private static String text(FriendlyByteBuf b) { return b.readUtf(128); }
    private static void text(FriendlyByteBuf b, String value) { b.writeUtf(value, 128); }

    private static void limits(FriendlyByteBuf b, Limits l) {
        b.writeBoolean(l.uploads); b.writeVarInt(l.maxPacked); b.writeVarInt(l.maxUnpacked);
        b.writeVarInt(l.uploadsGlobal); b.writeVarInt(l.uploadWindow);
        b.writeVarInt(l.pullsPerClient); b.writeVarInt(l.pullsGlobal);
    }
    private static Limits limits(FriendlyByteBuf b) {
        return new Limits(b.readBoolean(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt());
    }

    private static void values(FriendlyByteBuf b, Map<String, Float> values) {
        if (values.size() > MAX_VALUES) throw new IllegalArgumentException("Too many showcase values");
        b.writeVarInt(values.size());
        for (var v : values.entrySet()) { b.writeUtf(v.getKey(), 48); b.writeFloat(v.getValue()); }
    }

    private static Map<String, Float> values(FriendlyByteBuf b) {
        int count = b.readVarInt();
        if (count < 0 || count > MAX_VALUES) throw new IllegalArgumentException("Too many showcase values");
        if (count == 0) return Map.of();
        Map<String, Float> result = new LinkedHashMap<>(count);
        for (int i = 0; i < count; i++) {
            String key = b.readUtf(48);
            float value = b.readFloat();
            if (!Float.isFinite(value) || result.putIfAbsent(key, value) != null) {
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
