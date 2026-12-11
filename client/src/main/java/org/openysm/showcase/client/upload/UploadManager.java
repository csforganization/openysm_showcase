package org.openysm.showcase.client.upload;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.texture.ITextureMap;
import org.openysm.showcase.client.texture.OuterFileTexture;
import org.openysm.showcase.util.ResourceCleanupHelper;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.Identifier;
import org.apache.commons.lang3.time.StopWatch;

import java.lang.ref.WeakReference;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class UploadManager {

    private static final int UPLOAD_TIME_LIMIT_MS = 20;
    private static final int MAX_WORLD_PREPARATIONS = 16;
    private static final int WORLD_HANDOFF_TICKS = 20;

    private static long textureCounter = 0;
    private static long uploadTick;

    private static final IdentityHashMap<AbstractTexture, LocationReference> textureCache = new IdentityHashMap<>();
    // Keep a strong reference from deferred registration to the first normal render binding.
    private static final IdentityHashMap<AbstractTexture, TextureLocatable> worldHandoffs = new IdentityHashMap<>();
    private static final ArrayDeque<PendingUpload> pendingUploads = new ArrayDeque<>();
    private static final Queue<Release> retiredLocations = new ConcurrentLinkedQueue<>();
    private static final ArrayDeque<Release> pendingReleases = new ArrayDeque<>();

    private static final ExecutorService DECODER = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "OpenYSM texture decode");
        thread.setDaemon(true);
        return thread;
    });
    // One in flight, including a completed image not yet picked up. Never wait for it on the render thread.
    private static Decoding decoding;

    private record PendingUpload(AbstractTexture texture, TextureLocatable location) {
        boolean needed() {
            return !location.registered && !location.discarded && !location.worldDemandExpired();
        }
    }

    private record Decoding(PendingUpload upload, CompletableFuture<NativeImage> pixels) {}
    private record Release(AbstractTexture texture, LocationReference location, long due) {}

    /** Keep the same texture-manager ID until it is actually released, even if the handle is collected. */
    private static final class LocationReference extends WeakReference<TextureLocatable> {
        private final Identifier id;
        private boolean registered;

        LocationReference(TextureLocatable location) {
            super(location);
            this.id = location.resourceLocation;
        }
    }

    public static IResourceLocatable getOrCreateLocatable(AbstractTexture texture, boolean register) {
        return getOrCreateLocatableWithSize(texture, register, 200);
    }

    public static IResourceLocatable getOrCreateLocatableWithSize(AbstractTexture texture, boolean register, int sizeHint) {
        return locatable(texture, register, sizeHint, false);
    }

    private static TextureLocatable locatable(AbstractTexture texture, boolean register, int sizeHint, boolean worldOnly) {
        RenderSystem.assertOnRenderThread();
        var reference = textureCache.get(texture);
        if (reference != null) {
            TextureLocatable locatable = reference.get();
            if (locatable != null && !locatable.discarded && !locatable.worldDemandExpired()) {
                if (!worldOnly) {
                    if (locatable.worldDeadline != 0) {
                        locatable.worldDeadline = 0;
                        linkSuffixTextures(texture, locatable, false, sizeHint);
                    }
                }
                if (register) {
                    worldHandoffs.remove(texture);
                    if (!locatable.registered) registerTexture(texture, locatable, null);
                }
                return locatable;
            }
        }
        var locatable = reference == null ? new TextureLocatable(sizeHint) : new TextureLocatable(reference.id, sizeHint);
        if (worldOnly) locatable.worldDeadline = uploadTick + WORLD_HANDOFF_TICKS;
        if (!worldOnly) linkSuffixTextures(texture, locatable, register, sizeHint);
        textureCache.put(texture, new LocationReference(locatable));
        if (reference != null && reference.registered) {
            publishLocation(texture, locatable);
        } else if (register) {
            registerTexture(texture, locatable, null);
        } else {
            var upload = new PendingUpload(texture, locatable);
            if (worldOnly) pendingUploads.addFirst(upload);
            else pendingUploads.addLast(upload);
        }
        return locatable;
    }

    private static void linkSuffixTextures(AbstractTexture texture, TextureLocatable location,
                                           boolean register, int sizeHint) {
        if (!(texture instanceof ITextureMap mapped) || mapped.getSuffixTextures().isEmpty()) return;
        location.suffixTextures = new ArrayList<>(2);
        for (var suffix : mapped.getSuffixTextures().values()) {
            location.suffixTextures.add(locatable(suffix, register, sizeHint, false));
        }
    }

    /** Start preparation only for a visible, selected body texture, not at catalog or appearance receipt. */
    public static boolean prepareWorldTexture(AbstractTexture texture, boolean request) {
        if (!(texture instanceof OuterFileTexture outer)) return true;
        if (!request) return !outer.needsBackgroundDecode();
        RenderSystem.assertOnRenderThread();
        var handoff = worldHandoffs.get(texture);
        if (handoff != null && handoff.discarded && uploadTick >= handoff.retryAfter) {
            worldHandoffs.remove(texture);
            handoff = null;
        }
        if (handoff == null && !outer.needsBackgroundDecode()) return true;
        if (handoff == null) {
            if (worldHandoffs.size() >= MAX_WORLD_PREPARATIONS) return false;
            handoff = locatable(texture, false, 600, true);
            var preloaded = new PendingUpload(texture, handoff);
            if (handoff.worldDeadline == 0 && pendingUploads.remove(preloaded)) pendingUploads.addFirst(preloaded);
            worldHandoffs.put(texture, handoff);
        }
        handoff.handoffDeadline = uploadTick + WORLD_HANDOFF_TICKS;
        if (handoff.worldDeadline != 0) handoff.worldDeadline = handoff.handoffDeadline;
        return handoff.registered;
    }

    public static void removeTexture(AbstractTexture texture) {
        RenderSystem.assertOnRenderThread();
        worldHandoffs.remove(texture);
        var ref = textureCache.get(texture);
        var location = ref == null ? null : ref.get();
        // Registered locations may still have a rendering consumer. Let its owner retire the ID.
        if (location != null && (!location.registered || location.worldDeadline != 0)) {
            discard(texture, location);
        }
    }

    private static void discard(AbstractTexture texture, TextureLocatable location) {
        location.discarded = true;
        var ref = textureCache.get(texture);
        if (ref != null && ref.get() == location) {
            textureCache.remove(texture);
            if (location.registered) Minecraft.getInstance().getTextureManager().release(ref.id);
        }
    }

    public static void processPendingUploads() {
        RenderSystem.assertOnRenderThread();
        uploadTick++;
        if (worldHandoffs.entrySet().removeIf(entry -> {
            var handoff = entry.getValue();
            if (handoff.handoffDeadline >= uploadTick) return false;
            if (handoff.worldDeadline != 0) discard(entry.getKey(), handoff);
            return true;
        })) pendingUploads.removeIf(upload -> !upload.needed());
        for (Release retired; (retired = retiredLocations.poll()) != null;) {
            pendingReleases.add(new Release(retired.texture(), retired.location(), uploadTick + retired.due()));
        }
        var budget = StopWatch.createStarted();
        if (decoding != null && decoding.pixels().isDone()) {
            var completed = decoding;
            decoding = null;
            var upload = completed.upload();
            try (var image = completed.pixels().join()) {
                if (upload.needed()) registerTexture(upload.texture(), upload.location(), image);
            } catch (RuntimeException failure) {
                if (failure instanceof CompletionException && failure.getCause() instanceof Error error) throw error;
                if (upload.needed()) {
                    discard(upload.texture(), upload.location());
                    upload.location().retryAfter = uploadTick + WORLD_HANDOFF_TICKS;
                    OpenYsmShowcase.LOGGER.warn("Could not prepare an OpenYSM model texture", failure);
                }
            }
        }
        // Do not hold up small uploads behind a busy decoder, but keep visible requests first next tick.
        ArrayDeque<PendingUpload> waitingWorld = null;
        for (int remaining = pendingUploads.size(); remaining > 0 && budget.getTime() < UPLOAD_TIME_LIMIT_MS; remaining--) {
            var upload = pendingUploads.remove();
            if (!upload.needed()) continue;
            if (upload.texture() instanceof OuterFileTexture outer && outer.needsBackgroundDecode()) {
                if (decoding == null) {
                    decoding = new Decoding(upload, CompletableFuture.supplyAsync(outer::decode, DECODER));
                } else if (worldHandoffs.get(upload.texture()) == upload.location()) {
                    if (waitingWorld == null) waitingWorld = new ArrayDeque<>(MAX_WORLD_PREPARATIONS);
                    waitingWorld.addLast(upload);
                } else {
                    pendingUploads.addLast(upload);
                }
            } else {
                registerTexture(upload.texture(), upload.location(), null);
            }
        }
        if (waitingWorld != null) {
            while (!waitingWorld.isEmpty()) pendingUploads.addFirst(waitingWorld.removeLast());
        }
        for (int remaining = pendingReleases.size(); remaining > 0 && budget.getTime() < UPLOAD_TIME_LIMIT_MS; remaining--) {
            var release = pendingReleases.removeFirst();
            if (textureCache.get(release.texture()) != release.location()) continue;
            if (release.due() > uploadTick) {
                pendingReleases.addLast(release);
            } else {
                textureCache.remove(release.texture());
                Minecraft.getInstance().getTextureManager().release(release.location().id);
            }
        }
    }

    private static void registerTexture(AbstractTexture texture, TextureLocatable locatable, NativeImage decoded) {
        if (!locatable.registered) {
            if (texture instanceof OuterFileTexture outer) {
                if (decoded == null) outer.doLoad();
                else outer.loadDecoded(decoded);
            }
            Minecraft.getInstance().getTextureManager().register(locatable.resourceLocation, texture);
            publishLocation(texture, locatable);
        }
    }

    private static void publishLocation(AbstractTexture texture, TextureLocatable location) {
        var owner = textureCache.get(texture);
        owner.registered = true;
        ResourceCleanupHelper.registerCleanup(location, new Release(texture, owner, location.resolution), retiredLocations::add);
        location.markRegistered();
    }

    private static class TextureLocatable implements IResourceLocatable {

        private final Identifier resourceLocation;

        private final int resolution;

        private List<TextureLocatable> suffixTextures;

        private volatile boolean registered;
        private boolean discarded;
        // Zero means a normal eager or preload caller owns this location as well.
        private long worldDeadline;
        private long handoffDeadline;
        private long retryAfter;

        private boolean worldDemandExpired() {
            return !registered && worldDeadline != 0 && worldDeadline < uploadTick;
        }

        public TextureLocatable(Identifier resourceLocation, int resolution) {
            this.resourceLocation = resourceLocation;
            this.resolution = resolution;
        }

        TextureLocatable(int resolution) {
            this.resourceLocation = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "textures/" + ++textureCounter);
            this.resolution = resolution;
            this.registered = false;
        }

        @Override
        public Optional<Identifier> getResourceLocation() {
            return this.registered ? Optional.of(this.resourceLocation) : Optional.empty();
        }

        public void markRegistered() {
            this.registered = true;
        }
    }
}