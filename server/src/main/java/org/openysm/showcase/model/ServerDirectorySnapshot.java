package org.openysm.showcase.model;

import com.google.common.collect.ImmutableMap;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.internal.security.YSMByteBuf;
import org.openysm.showcase.internal.security.YsmCrypt;
import org.openysm.showcase.model.format.ServerModelData;
import org.openysm.showcase.model.format.ServerPackInfo;
import org.openysm.showcase.network.NetworkHandler;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Models, pack metadata and animation IDs become visible as a single scan generation. */
final class ServerDirectorySnapshot {
    // Leave room for the per-connection envelope inside the existing fragment limit.
    private static final int MAX_TAIL = NetworkHandler.MAX_DIRECTORY_PAYLOAD - 256;
    final Map<String, ServerModelData> models;
    final Map<String, ServerPackInfo> packs;
    final IntSet animationKeys;
    private final byte[] key;
    private volatile Listing listing;

    ServerDirectorySnapshot(Map<String, ServerModelData> models, Map<String, ServerPackInfo> packs, byte[] key) {
        this.models = ImmutableMap.copyOf(models);
        this.packs = ImmutableMap.copyOf(packs);
        this.key = key.clone();
        var keys = new IntOpenHashSet(models.size());
        for (var model : models.values()) keys.add(model.getLoadedModelData().getHashId());
        this.animationKeys = IntSets.unmodifiable(keys);
    }

    void writeKey(YSMByteBuf out) {
        out.getRawBuf().writeBytes(key);
    }

    // Only synchronization workers need the encoded listing. Private LAN guests never build it.
    Listing listing(boolean visible) {
        if (!visible) return Listing.EMPTY;
        var result = listing;
        if (result != null) return result;
        synchronized (this) {
            if (listing == null) listing = encode();
            return listing;
        }
    }

    private Listing encode() {
        var hashes = new HashSet<UUID>();
        try (var out = new YSMByteBuf(Unpooled.buffer(256, MAX_TAIL))) {
            int count = 0;
            for (var model : models.values()) if (!BundledModels.contains(model.getModelId())) count++;
            out.writeVarInt(count);
            for (var model : models.values()) {
                if (BundledModels.contains(model.getModelId())) continue;
                long[] id = YsmCrypt.calculateModelHashes(model.getLoadedModelData().getModelHash(), key);
                out.writeVarLong(id[0]);
                out.writeVarLong(id[1]);
                hashes.add(new UUID(id[0], id[1]));
                out.writeString(model.getModelId());
                out.writeVarInt(0); // Reserved field.
                out.writeVarInt(model.isCustomSkinModel() ? 1 : 0);
                out.writeVarInt(32);
            }
            int packStart = out.getRawBuf().writerIndex();
            try {
                writePacks(out);
            } catch (IndexOutOfBoundsException tooLarge) {
                // A large pack description should not make every otherwise usable model disappear.
                out.getRawBuf().writerIndex(packStart);
                out.writeVarInt(0);
                out.writeVarInt(0);
                OpenYsmShowcase.LOGGER.warn("[YSM] Pack metadata exceeds the directory packet limit. Sending model IDs only.");
            }
            return new Listing(out.toArray(), Set.copyOf(hashes));
        } catch (IndexOutOfBoundsException tooLarge) {
            OpenYsmShowcase.LOGGER.warn("[YSM] Model list exceeds the directory packet limit. Reduce the served catalog and reload.");
            return Listing.EMPTY;
        }
    }

    private void writePacks(YSMByteBuf out) {
        out.writeVarInt(packs.size());
        for (var pack : packs.values()) {
            out.writeString(pack.folderPath);
            out.writeVarInt(0); // Deferred directories omit icons.
            if (pack.name != null || pack.description != null) {
                out.writeVarInt(1);
                out.writeString(pack.name);
                out.writeString(pack.description);
            } else {
                out.writeVarInt(0);
            }
            out.writeVarInt(pack.lang == null ? 0 : pack.lang.size());
            if (pack.lang == null) continue;
            for (var language : pack.lang.entrySet()) {
                out.writeString(language.getKey());
                out.writeVarInt(language.getValue().size());
                for (var item : language.getValue().entrySet()) {
                    out.writeString(item.getKey());
                    out.writeString(item.getValue());
                }
            }
        }
        out.writeVarInt(0);
    }

    /** Only the immutable tail is common. The envelope, catalog token and cursor belong to the connection. */
    static final class Listing {
        private static final Listing EMPTY = new Listing(new byte[3], Set.of()); // No models, packs or extensions.
        private final byte[] bytes;
        private final Set<UUID> hashes;

        private Listing(byte[] bytes, Set<UUID> hashes) {
            this.bytes = bytes;
            this.hashes = hashes;
        }

        void write(YSMByteBuf out) {
            out.getRawBuf().writeBytes(bytes);
        }

        Set<UUID> hashes() {
            return hashes;
        }
    }
}
