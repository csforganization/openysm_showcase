package org.openysm.showcase.publication.test;

import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityGarageKit;
import com.github.tartaricacid.touhoulittlemaid.blockentity.BlockEntityStatue;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity.state.GarageKitRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.blockentity.state.StatueRenderState;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.EntityMaidRenderer;
import com.github.tartaricacid.touhoulittlemaid.init.InitBlocks;
import net.minecraft.world.item.Items;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidFrame;
import com.github.tartaricacid.touhoulittlemaid.client.gui.entity.maid.AbstractMaidContainerGui;
import com.github.tartaricacid.touhoulittlemaid.client.gui.sound.MaidSoundPackGui;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.github.tartaricacid.touhoulittlemaid.network.message.OpenMaidGuiPackage;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.entity.projectile.Projectile;
import org.openysm.showcase.capability.ProjectileCapability;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.gui.AnimationRouletteScreen;
import org.openysm.showcase.client.gui.PlayerModelScreen;
import org.openysm.showcase.client.gui.ShowcaseModeScreen;
import org.openysm.showcase.client.gui.button.ModelButton;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.internal.gui.ModelSettingsScreen;
import org.openysm.showcase.internal.gui.ModernAnimationRouletteScreen;
import org.openysm.showcase.internal.gui.OptionScreen;
import org.openysm.showcase.internal.gui.components.BooleanOptionRow;
import org.openysm.showcase.publication.test.mixin.MaidKeyboardInvoker;
import org.openysm.showcase.publication.test.mixin.MaidPickingInvoker;

import static org.lwjgl.glfw.GLFW.*;
import org.openysm.showcase.internal.gui.ModernPlayerTextureScreen;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidModelScreen;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/** Drives the real Liequan menu and records only completed world body submissions. */
public final class MaidFixtureClient implements ClientModInitializer {
    private static final String SHOWCASE = "gui.openysm_showcase.showcase.";
    private static final String PREFIX = SHOWCASE + "maid.";
    private static final String TEXTURE = "gui.openysm_showcase.model.texture";
    private static final String DONE = "gui.openysm_showcase.config.done";
    private static final int TARGET_OUTLINE = 0xFFFFCC55;
    private static final Map<UUID, Draw> DRAWS = new HashMap<>();
    private static final AtomicLong REQUESTS = new AtomicLong();
    private static final Map<UUID, Long> QUERIES = new ConcurrentHashMap<>();

    public static void observeQuery(UUID maid) {
        QUERIES.merge(maid, 1L, Long::sum);
    }
    private static volatile String maidUploadHeader = "";
    private static volatile String playerUploadHeader = "";
    private static volatile String lookPullHeader = "";

    public static void observeUploadHeader(LookProtocol.UploadPart part) {
        if (part.offset() != 0 || part.bytes().length < 8) return;
        String header = java.util.HexFormat.of().formatHex(part.bytes(), 0, 8);
        if (part.intent() < 0) maidUploadHeader = header;
        else playerUploadHeader = header;
    }

    public static void observePullHeader(LookProtocol.PullPart part) {
        if (part.offset() == 0 && part.bytes().length >= 8) lookPullHeader = java.util.HexFormat.of().formatHex(part.bytes(), 0, 8);
    }
    private static final Map<UUID, OutlineDraw> OUTLINES = new HashMap<>();
    private record OutlineDraw(int color, long count, UUID hit, boolean sneaking, boolean selected) {}
    private static final Map<UUID, LookProtocol.MaidAppearance> APPEARANCES = new ConcurrentHashMap<>();
    private static final Map<UUID, LookProtocol.MaidState> PLAYBACK = new ConcurrentHashMap<>();
    private static final Map<UUID, LookProtocol.MaidFormApplied> FORMS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> APPEARANCE_PACKETS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> STATE_PACKETS = new ConcurrentHashMap<>();
    private record Draw(String body, long count, int cubes, String texture, float roll, float syncPitch, boolean sitting, float walkSpeed,
                        float footWorldY, float footLift, float hipWorldY, String clip) {}
    private static final Map<UUID, Boolean> BEGGING = new HashMap<>();
    private static final Map<UUID, Map<String, Float>> PROBES = new HashMap<>();
    public static void observeProbes(EntityMaid maid, Map<String, Float> probes, boolean begging) {
        PROBES.put(maid.getUUID(), probes);
        BEGGING.put(maid.getUUID(), begging);
    }
    private record SubmittedBody(float rootOffset, float headY, int finiteVertices, int invalidVertices, float minY, float maxY) {}
    private static final Map<UUID, SubmittedBody> BODY_GEOMETRY = new HashMap<>();

    public static void observeBodyGeometry(EntityMaid maid, float rootOffset, float headY, int finiteVertices,
                                           int invalidVertices, float minY, float maxY) {
        BODY_GEOMETRY.put(maid.getUUID(), new SubmittedBody(rootOffset, headY, finiteVertices, invalidVertices, minY, maxY));
    }

    private static final Map<UUID, Integer> NATIVE_FRAMES = new HashMap<>();
    private static final AtomicLong CONFIG_REQUESTS = new AtomicLong();
    public static void observeConfigRequest() { CONFIG_REQUESTS.incrementAndGet(); }
    private static MaidModelScreen observedPicker;
    private static String pickerName = "";
    private static String pickerPreview = "";

    public static void observePickerName(MaidModelScreen picker, String name) {
        observedPicker = picker;
        pickerName = name;
    }

    public static void observePickerPreview(MaidModelScreen picker, String model) {
        if (observedPicker == picker) pickerPreview = model;
    }

    private final EntityMaid[] maids = new EntityMaid[2];
    private static final net.minecraft.sounds.SoundEvent VOICE = net.minecraft.sounds.SoundEvent.createVariableRangeEvent(
            net.minecraft.resources.Identifier.parse("minecraft:entity.villager.ambient"));
    private record VoiceProbe(com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidSoundInstance ordinary,
                              com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidSoundInstance preview,
                              com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidAISoundInstance ai) {
        VoiceProbe(EntityMaid maid) {
            this(new com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidSoundInstance(VOICE, "fixture", maid),
                    new com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidSoundInstance(VOICE, "fixture", maid, true),
                    new com.github.tartaricacid.touhoulittlemaid.client.sound.data.MaidAISoundInstance(maid, new byte[0]));
        }
    }
    private final EntityMaid[] previousMaids = new EntityMaid[2];
    private final VoiceProbe[] voices = new VoiceProbe[2];
    private final UUID[] identities = new UUID[2];
    private final int[] instances = new int[2];
    private ClientLevel level;
    private int levelGeneration;

    private final String role = System.getProperty("showcase.test.role");
    private String lastAction = "";
    private String lastState = "";

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    public static void observeRequest() {
        REQUESTS.incrementAndGet();
    }

    public static void observeAppearance(LookProtocol.MaidAppearance appearance) {
        APPEARANCES.put(appearance.maid(), appearance);
        APPEARANCE_PACKETS.merge(appearance.maid(), 1L, Long::sum);
        PLAYBACK.put(appearance.maid(), new LookProtocol.MaidState(appearance.maid(), appearance.revision(), appearance.playback()));
    }

    public static void observePlayback(LookProtocol.MaidState state) {
        PLAYBACK.put(state.maid(), state);
        STATE_PACKETS.merge(state.maid(), 1L, Long::sum);
    }

    public static void observeValues(LookProtocol.ValueChanges changes) {
        var previous = PLAYBACK.get(changes.subject());
        if (previous == null || previous.revision() != changes.revision()) return;
        var next = changes.apply(previous.maid(), previous.revision(), previous.playback());
        observePlayback(new LookProtocol.MaidState(previous.maid(), previous.revision(), next));
    }

    public static void observeForm(LookProtocol.MaidFormApplied form) {
        FORMS.put(form.maid(), form);
    }

    public static void observeOutline(EntityMaid maid, int outline) {
        var client = Minecraft.getInstance();
        UUID hit = client.hitResult instanceof EntityHitResult entityHit ? entityHit.getEntity().getUUID() : null;
        boolean selected = org.openysm.showcase.internal.compat.touhoulittlemaid.client.MaidRoulette.shouldOutline(maid);
        OUTLINES.compute(maid.getUUID(), (id, previous) -> new OutlineDraw(outline,
                previous == null ? 1 : previous.count() + 1, hit, client.player.isShiftKeyDown(), selected));
    }

    public static void observe(EntityMaid maid, String body) {
        if (Minecraft.getInstance().gui.screen() == null) NATIVE_FRAMES.merge(maid.getUUID(), 1, Integer::sum);
        observe(maid, body, 0, "", Float.NaN, Float.NaN, false, 0, Float.NaN, Float.NaN, Float.NaN, "native");
    }

    public static void observe(EntityMaid maid, String body, int cubes, String texture, float roll, float syncPitch, boolean sitting, float walkSpeed,
                               float footWorldY, float footLift, float hipWorldY, String clip) {
        if (Minecraft.getInstance().gui.screen() != null) return;
        WireTap.observeCutover(maid.getUUID(), body);
        DRAWS.compute(maid.getUUID(), (id, previous) ->
                new Draw(body, previous == null ? 1 : previous.count() + 1, cubes, texture, roll, syncPitch, sitting, walkSpeed, footWorldY, footLift, hipWorldY, clip));
    }

    private void tick(Minecraft client) {
        var policy = ShowcaseClient.policy();
        if (client.level == null || client.player == null || policy == null) return;
        if (level != client.level) {
            level = client.level;
            levelGeneration++;
        }
        String ids = Signals.read("maid-ids");
        String[] parts = ids.split(" ");
        for (int i = 0; i < maids.length; i++) {
            var entity = parts.length == 2 ? level.getEntity(Integer.parseInt(parts[i])) : null;
            maids[i] = entity instanceof EntityMaid maid ? maid : null;
            if (maids[i] != null && maids[i] != previousMaids[i]) {
                previousMaids[i] = maids[i];
                voices[i] = new VoiceProbe(maids[i]);
                identities[i] = maids[i].getUUID();
                instances[i]++;
            }
        }
        String action = Signals.read("action-" + role);
        boolean applied = !action.isEmpty() && !action.equals(lastAction) && apply(client, action.split(" "));
        var state = new StringBuilder();
        state.append("policy=").append(policy.maidModels()).append('\n');
        state.append("gameTime=").append(level.getLevelData().getGameTime()).append('\n');
        state.append("persistActions=").append(policy.limits().persistActions()).append('\n');
        state.append("localRefresh=").append(ClientModelManager.getLocalRefreshStatus()).append('\n');
        state.append("configRequests=").append(CONFIG_REQUESTS.get()).append('\n');
        state.append("operator=").append(policy.operator()).append('\n');
        state.append("protocolGeneration=").append(LookProtocol.VERSION).append('\n');
        state.append("defaultMode=").append(policy.defaultMode()).append('\n');
        state.append("defaultMaidMode=").append(policy.defaultMaidMode()).append('\n');
        state.append("focus=").append(client.isWindowActive()).append('\n');
        state.append("mouseGrabbed=").append(client.mouseHandler.isMouseGrabbed()).append('\n');
        state.append("sneak=").append(client.player.isShiftKeyDown()).append('\n');
        state.append("hit=").append(client.hitResult instanceof EntityHitResult hit ? hit.getEntity().getUUID() : "").append('\n');
        var screen = client.gui.screen();
        if (screen != null) {
            for (var mode : LookProtocol.Mode.values()) {
                if (widget(screen, buttonKey(PREFIX + "mode." + mode.name().toLowerCase(Locale.ROOT)), false)
                        instanceof ShowcaseModeScreen.ModeButton button) {
                    if (button.selected()) state.append("selectedMode=").append(mode).append('\n');
                    state.append("available").append(mode).append('=').append(button.active).append('\n');
                }
            }
        }
        if (screen instanceof MaidModelScreen) {
            if (screen == observedPicker) {
                state.append("pickerName=").append(pickerName).append('\n');
                state.append("pickerPreview=").append(pickerPreview).append('\n');
            }
            check(widget(screen, buttonKey(PREFIX + "clear_local"), false) == null
                    && widget(screen, buttonKey(PREFIX + "forget_saved"), false) == null, "Unexpected clear model control");
            state.append("textureButton=").append(widget(screen, buttonKey(TEXTURE)) != null).append('\n');
        } else if (screen instanceof ModernPlayerTextureScreen textures) {
            state.append("textureModel=").append(ClientModelCatalog.displayPath(textures.modelId)).append('\n');
            state.append("selectedTexture=").append(textures.currentTextureName()).append('\n');
        }
        var pos = client.player.position();
        state.append("playerPos=").append(pos).append('\n');
        double expectedZ = role.equals("Publisher") ? 5.7 : 4.7;
        state.append("onStage=").append(pos.distanceToSqr(8, 81.25, expectedZ) < 0.25).append('\n');
        state.append("tracked=").append(maids[0] != null).append(',').append(maids[1] != null).append('\n');
        state.append("level=").append(level.dimension().identifier()).append(':').append(levelGeneration).append('\n');
        state.append("screen=").append(client.gui.screen() == null ? "world" : client.gui.screen().getClass().getSimpleName()).append('\n');
        state.append("requests=").append(REQUESTS.get()).append('\n');
        state.append("width=").append(client.getWindow().getGuiScaledWidth()).append('\n');
        state.append("height=").append(client.getWindow().getGuiScaledHeight()).append('\n');
        state.append("selfMode=").append(ShowcaseClient.mode()).append('\n');
        state.append("maidUploadHeader=").append(maidUploadHeader).append('\n');
        state.append("playerUploadHeader=").append(playerUploadHeader).append('\n');
        state.append("lookPullHeader=").append(lookPullHeader).append('\n');
        var publisher = level.players().stream().filter(player -> player.getScoreboardName().equals("Publisher")).findFirst().orElse(null);
        var playerLook = publisher == null ? null : ShowcaseClient.appearance(publisher.getUUID());
        state.append("playerLook=").append(playerLook == null ? "" : playerLook.sha256()).append('\n');
        state.append("playerLookReady=").append(playerLook != null && ShowcaseClient.remoteAssembly(publisher.getUUID()) != null).append('\n');
        state.append("packs=").append(WireTap.PACK_CALLS.get()).append('\n');
        state.append("offers=").append(WireTap.OFFERS.get()).append('\n');
        state.append("up=").append(WireTap.UP_BYTES.get()).append('\n');
        state.append("pulls=").append(WireTap.PULLS.get()).append('\n');
        state.append("down=").append(WireTap.DOWN_BYTES.get()).append('\n');
        WireTap.appendCutover(state);
        var upload = WireTap.upload;
        if (upload != null) state.append("result=").append(upload.intent()).append(':').append(upload.ok())
                .append(':').append(upload.status()).append('\n');
        for (int i = 0; i < maids.length; i++) {
            var maid = maids[i];
            var uuid = identities[i];
            if (uuid == null) continue;
            state.append("uuid").append(i).append('=').append(uuid).append('\n');
            state.append("queries").append(i).append('=').append(QUERIES.getOrDefault(uuid, 0L)).append('\n');
            var outline = OUTLINES.get(uuid);
            if (outline != null) {
                state.append("outline").append(i).append('=').append(outline.color() == TARGET_OUTLINE).append('\n');
                state.append("outlineColor").append(i).append('=').append(Integer.toHexString(outline.color())).append('\n');
                state.append("outlineFrames").append(i).append('=').append(outline.count()).append('\n');
                state.append("outlineHit").append(i).append('=').append(outline.hit() == null ? "" : outline.hit()).append('\n');
                state.append("outlineSneak").append(i).append('=').append(outline.sneaking()).append('\n');
                state.append("outlineSelected").append(i).append('=').append(outline.selected()).append('\n');
            }
            var appearance = APPEARANCES.get(uuid);
            if (appearance != null) {
                state.append("wireEntityId").append(i).append('=').append(appearance.entityId()).append('\n');
                state.append("mode").append(i).append('=').append(appearance.mode()).append('\n');
                state.append("revision").append(i).append('=').append(appearance.revision()).append('\n');
                state.append("wireModel").append(i).append('=').append(appearance.model()).append('\n');
                state.append("wireTexture").append(i).append('=').append(appearance.texture()).append('\n');
                state.append("sha").append(i).append('=').append(appearance.sha256()).append('\n');
                state.append("packed").append(i).append('=').append(appearance.packedBytes()).append('\n');
                state.append("unpacked").append(i).append('=').append(appearance.unpackedBytes()).append('\n');
                state.append("appearancePackets").append(i).append('=').append(APPEARANCE_PACKETS.get(uuid)).append('\n');
            }
            var packet = PLAYBACK.get(uuid);
            if (packet != null) {
                state.append("playRevision").append(i).append('=').append(packet.revision()).append('\n');
                state.append("action").append(i).append('=').append(packet.playback().action()).append('\n');
                state.append("start").append(i).append('=').append(packet.playback().start()).append('\n');
                state.append("end").append(i).append('=').append(packet.playback().end()).append('\n');
                state.append("locked").append(i).append('=').append(packet.playback().locked()).append('\n');
                state.append("held").append(i).append('=').append(packet.playback().hold()).append('\n');
                state.append("resumed").append(i).append('=').append(packet.playback().resumed()).append('\n');
                state.append("valueCount").append(i).append('=').append(packet.playback().values().size()).append('\n');
                var values = packet.playback().values();
                state.append("values").append(i).append('=').append(new java.util.TreeMap<>(values)).append('\n');
                state.append("typedValues").append(i).append('=')
                        .append(values.get("v.roaming.fixture_state") instanceof Number).append(',')
                        .append(values.get("v.fixture_number") instanceof Number).append(',')
                        .append(values.get("v.fixture_radio") instanceof String).append('\n');
                state.append("statePackets").append(i).append('=').append(STATE_PACKETS.getOrDefault(uuid, 0L)).append('\n');
            }
            var form = FORMS.get(uuid);
            if (form != null) {
                state.append("form").append(i).append('=').append(form.revision()).append(':')
                        .append(form.form().buttonId()).append(':').append(form.form().index()).append(':')
                        .append(form.form().input()).append('\n');
            }
            state.append("instance").append(i).append('=').append(instances[i]).append('\n');
            if (maid != null) {
                var voice = voices[i];
                state.append("voice").append(i).append('=').append(voice.ordinary().canPlaySound()).append('\n');
                state.append("aiVoice").append(i).append('=').append(voice.ai().canPlaySound()).append('\n');
                state.append("previewVoice").append(i).append('=').append(voice.preview().canPlaySound()).append('\n');
                state.append("begging").append(i).append('=').append(BEGGING.getOrDefault(uuid, false)).append('\n');
                state.append("health").append(i).append('=').append(maid.getHealth()).append('\n');
                state.append("nativeFrames").append(i).append('=').append(NATIVE_FRAMES.getOrDefault(uuid, 0)).append('\n');
                var sound = WireTap.maidSounds(uuid);
                state.append("sounds").append(i).append('=').append(sound.count()).append('\n');
                state.append("soundTick").append(i).append('=').append(sound.tick()).append('\n');
                state.append("entityId").append(i).append('=').append(maid.getId()).append('\n');
                state.append("maidPos").append(i).append('=').append(maid.position()).append('\n');
                state.append("onGround").append(i).append('=').append(maid.onGround()).append('\n');
                var vehicle = maid.getVehicle();
                state.append("vehicle").append(i).append('=').append(vehicle == null ? "" : vehicle.getId()).append('\n');
                state.append("rideY").append(i).append('=').append(vehicle == null ? 0 : maid.getY() - vehicle.getY()).append('\n');
                state.append("passenger").append(i).append('=').append(maid.isPassenger()).append('\n');
                state.append("inRange").append(i).append('=').append(client.player.distanceToSqr(maid) < 25).append('\n');
                state.append("owned").append(i).append('=').append(maid.isOwnedBy(client.player)).append('\n');
                state.append("edit").append(i).append('=').append(ShowcaseMaidClient.canEdit(maid)).append('\n');
                state.append("model").append(i).append('=').append(ShowcaseMaidClient.currentModel(maid)).append('\n');
                state.append("texture").append(i).append('=').append(ShowcaseMaidClient.currentTexture(maid)).append('\n');
                var resolved = ShowcaseMaidClient.peekLook(maid);
                state.append("readyAssembly").append(i).append('=').append(resolved == null ? 0 : System.identityHashCode(resolved.assembly())).append('\n');
            }
            var draw = DRAWS.get(uuid);
            var geometry = BODY_GEOMETRY.get(uuid);
            if (geometry != null) {
                state.append("rootOffset").append(i).append('=').append(geometry.rootOffset()).append('\n')
                        .append("headWorldY").append(i).append('=').append(geometry.headY()).append('\n')
                        .append("finiteVertices").append(i).append('=').append(geometry.finiteVertices()).append('\n')
                        .append("invalidVertices").append(i).append('=').append(geometry.invalidVertices()).append('\n')
                        .append("bodyMinY").append(i).append('=').append(geometry.minY()).append('\n')
                        .append("bodyMaxY").append(i).append('=').append(geometry.maxY()).append('\n');
            }
            if (draw != null) {
                for (var probe : PROBES.getOrDefault(uuid, Map.of()).entrySet()) {
                    state.append(probe.getKey()).append(i).append('=').append(probe.getValue()).append('\n');
                }
                state.append("draw").append(i).append('=').append(draw.body()).append('\n');
                state.append("draws").append(i).append('=').append(draw.count()).append('\n');
                state.append("cubes").append(i).append('=').append(draw.cubes()).append('\n');
                state.append("textureDraw").append(i).append('=').append(draw.texture()).append('\n');
                state.append("roll").append(i).append('=').append(draw.roll()).append('\n');
                state.append("syncPitch").append(i).append('=').append(draw.syncPitch()).append('\n');
                state.append("sitting").append(i).append('=').append(draw.sitting()).append('\n');
                state.append("walkSpeed").append(i).append('=').append(draw.walkSpeed()).append('\n');
                state.append("footWorldY").append(i).append('=').append(draw.footWorldY()).append('\n');
                state.append("footLift").append(i).append('=').append(draw.footLift()).append('\n');
                state.append("hipWorldY").append(i).append('=').append(draw.hipWorldY()).append('\n');
                state.append("clip").append(i).append('=').append(draw.clip()).append('\n');
            }
        }
        String cutoverId = Signals.read("maid-cutover-arrow-id");
        if (!cutoverId.isEmpty() && level.getEntity(Integer.parseInt(cutoverId)) instanceof Projectile arrow
                && maids[1] != null && arrow.getOwner() == maids[1]) {
            var cap = ProjectileCapability.get(arrow).orElse(null);
            if (cap != null) state.append("cutoverScale=").append(cap.hasTransientModel()
                    ? Float.toString(WireTap.boneScale(cap, "roaming_probe")) : "vanilla").append('\n');
        }
        String arrowId = Signals.read("maid-arrow-id");
        if (!arrowId.isEmpty() && maids[0] != null && level.getEntity(Integer.parseInt(arrowId)) instanceof Projectile arrow
                && arrow.getOwner() == maids[0]) {
            var projectile = ProjectileCapability.get(arrow).orElse(null);
            if (projectile != null) {
                var look = ShowcaseMaidClient.peekLook(maids[0]);
                String binding = "other";
                if (!projectile.hasTransientModel()) binding = "vanilla";
                else if (look != null && projectile.isModelReady()
                        && projectile.matchesAttachment(maids[0], look.revision(), look.assembly())) {
                    binding = Long.toString(look.revision());
                }
                state.append("maidArrow=").append(maids[0].getUUID()).append(':').append(binding).append('\n');
            }
        }
        String next = state.toString();
        if (!next.equals(lastState)) {
            Signals.write("state-" + role, next);
            lastState = next;
        }
        if (applied) {
            lastAction = action;
            Signals.write("applied-" + role, action);
        }
    }

    private static void checkDisplays(Minecraft client, String expected) {
        var lib = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("libjf-data-v0");
        if (!expected.equals("any") && lib.isPresent() != expected.equals("libjf")) {
            throw new AssertionError("Wrong LibJF control: " + lib);
        }

        // Different positions force two cache misses. The second pass must use the cached entities.
        var pos = client.player.blockPosition().south(2);
        var data = new net.minecraft.nbt.CompoundTag();
        data.putString("id", "touhou_little_maid:maid");
        var statue = new BlockEntityStatue(pos, InitBlocks.STATUE.defaultBlockState());
        statue.setLevel(client.level);
        statue.setAllData(BlockEntityStatue.Size.TINY, true, pos, List.of(pos), data.copy());
        var kit = new BlockEntityGarageKit(pos.east(), InitBlocks.GARAGE_KIT.defaultBlockState());
        kit.setLevel(client.level);
        kit.setExtraData(data.copy());
        var dispatcher = client.getBlockEntityRenderDispatcher();
        for (int pass = 0; pass < 2; pass++) {
            StatueRenderState a = dispatcher.tryExtractRenderState(statue, 0f, null, true);
            GarageKitRenderState b = dispatcher.tryExtractRenderState(kit, 0f, null, false);
            if (a == null || a.entityRenderState == null || b == null || b.entityRenderState == null)
                throw new AssertionError("Missing maid display on pass " + pass
                        + ", statue=" + (a == null ? "culled" : a.entityRenderState != null)
                        + ", kit=" + (b == null ? "culled" : b.entityRenderState != null));
        }
        if (!data.equals(statue.getExtraMaidData()) || !data.equals(kit.getExtraData()))
            throw new AssertionError("Maid display modified its source data");
        var maid = new EntityMaid(client.level);
        if (maid.isInvulnerable()) throw new AssertionError("Unexpected initial invulnerability");
        maid.setInvulnerable(true);
        if (!maid.isInvulnerable()) throw new AssertionError("Lost runtime invulnerability");
        checkWorkTool(client, maid);
    }

    private static void checkWorkTool(Minecraft client, EntityMaid maid) {
        String signal = "maid-tool-" + System.getProperty("showcase.test.role");
        maid.setId(Integer.MAX_VALUE - 123); // render-only fixture, never inserted into the level
        var renderer = (EntityMaidRenderer) client.getEntityRenderDispatcher().getRenderer(maid);
        var frame = renderer.createRenderState();
        var animation = maid.getAnimationManager();
        try {
            // Liequan 1.7.3 predates the temporary work tool. Keep probing its normal equipment separately.
            var show = animation.getClass().getMethod("showWorkItem", net.minecraft.world.item.Item.class);
            check(maid.getMainHandItem().isEmpty(), "Expected a newly created empty-handed maid");
            // First extraction initializes lazy task data just as the first world frame would.
            renderer.extractRenderState(maid, frame, 0.25f);
            check(frame.rightHandItemState.isEmpty() && frame.leftHandItemState.isEmpty(),
                    "New maid unexpectedly rendered a held item");
            show.invoke(animation, Items.IRON_HOE);
            for (int elapsed = 0; elapsed <= 5; elapsed++, maid.tickCount++) {
                renderer.extractRenderState(maid, frame, 0.25f);
                check(frame instanceof MaidFrame captured && captured.openysm_showcase$partialTick() == 0.25f,
                        "Missing Showcase frame capture");
                boolean held = !frame.rightHandItemState.isEmpty() || !frame.leftHandItemState.isEmpty();
                check(held == (elapsed < 5) && maid.getMainHandItem().isEmpty(),
                        "Work tool must be visible for five ticks without replacing equipment at tick " + elapsed
                                + " (visible=" + held + ", equipped=" + maid.getMainHandItem() + ")");
            }
            Signals.write(signal, "Showcase captured the temporary work tool for five ticks, then cleared it. Equipment stayed empty.");
        } catch (NoSuchMethodException unavailable) {
            Signals.write(signal, "No temporary work tool API in this Liequan build.");
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Could not exercise the Liequan work tool", failure);
        }
    }

    private boolean apply(Minecraft client, String[] action) {
        Screen screen = client.gui.screen();
        switch (action[0]) {
            case "maid-display" -> {
                // A server teleport can move the player a frame before the render camera.
                // Wait for the real camera to arrive so the dispatcher does not distance-cull the probes.
                var camera = client.gameRenderer.mainCamera();
                if (!camera.isInitialized() || camera.position().distanceToSqr(client.player.position()) > 36) return false;
                checkDisplays(client, action[1]);
            }
            case "maid-creative-item" -> {
                if (!client.player.getAbilities().instabuild) return false;
                var id = net.minecraft.resources.Identifier.parse("touhou_little_maid:smart_slab_empty");
                var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id).orElseThrow();
                client.gameMode.handleCreativeModeItemAdd(item.getDefaultInstance(), 36);
            }
            case "maid-creative-confirm" -> {
                return client.level != null && client.player != null && ShowcaseClient.policy() != null;
            }
            case "upload-barrier" -> WireTap.armUploadBarrier(action[1]);
            case "upload-release" -> WireTap.releaseUploadOffer();
            case "cutover-values" -> {
                var maid = maids[1];
                var look = APPEARANCES.get(maid.getUUID());
                ClientPlayNetworking.send(new LookProtocol.ToServer(new LookProtocol.MaidValues(maid.getUUID(),
                        look.revision(), Map.of("v.roaming.fixture_cutover", 1.5f), true)));
            }
            case "cutover-arm" -> {
                var look = ShowcaseMaidClient.peekLook(maids[1]);
                WireTap.armAttachments(-1, Integer.parseInt(Signals.read("maid-cutover-arrow-id")), look.revision(), look.assembly());
                WireTap.armCutover(UUID.fromString(action[1]), action[2]);
            }
            case "cutover-release" -> WireTap.releaseCutover(action[1]);
            case "cutover-picker" -> {
                var maid = maids[Integer.parseInt(action[1])];
                if (maid == null || !ShowcaseMaidClient.canEdit(maid)) return false;
                client.gui.setScreen(new MaidModelScreen(maid));
            }
            case "open" -> {
                var maid = maids[Integer.parseInt(action[1])];
                if (maid == null) return false;
                var packet = new OpenMaidGuiPackage(maid.getId());
                check(ClientPlayNetworking.canSend(packet.type()), "Missing native Liequan open channel");
                ClientPlayNetworking.send(packet);
            }
            case "sound", "picker" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> panel)) return false;
                check(panel.getMaid() == maids[Integer.parseInt(action[1])], "Native menu opened a different maid");
                var sound = (AbstractWidget) field(AbstractMaidContainerGui.class, panel, "sound");
                int left = (int) field(AbstractContainerScreen.class, panel, "leftPos");
                int top = (int) field(AbstractContainerScreen.class, panel, "topPos");
                var picker = panel.getEventAddButtons().get("openysm_showcase:maid_model");
                check(picker != null && panel.children().contains(sound) && panel.children().contains(picker),
                        "Original Sound or Showcase widget is missing from native menu children");
                check(sound.getX() == left + 52 && picker.getX() == left + 42 && sound.getY() == top + 14
                        && picker.getY() == sound.getY() && sound.getWidth() == 9 && sound.getHeight() == 9
                        && picker.getWidth() == 9 && picker.getHeight() == 9, "Unexpected native Sound/Showcase layout");
                if (action[0].equals("sound")) {
                    click(panel, sound);
                    check(client.gui.screen() instanceof MaidSoundPackGui, "Native Sound button failed to open sound packs");
                } else {
                    click(panel, picker);
                    check(client.gui.screen() instanceof MaidModelScreen, "Showcase icon failed to open the maid picker");
                }
            }
            case "card", "current-card" -> {
                check(screen instanceof MaidModelScreen, "Expected the maid model picker");
                var search = screen.children().stream().filter(EditBox.class::isInstance)
                        .map(EditBox.class::cast).findFirst().orElseThrow();
                if (!search.getValue().equals(action[1])) {
                    search.setValue("");
                    click(screen, search);
                    // PlayerModelScreen rebuilds its filtered cards on real typing, not on EditBox.setValue.
                    action[1].codePoints().forEach(codepoint ->
                            check(screen.charTyped(new CharacterEvent(codepoint)), "Picker did not accept search input"));
                    screen.mouseClicked(new MouseButtonEvent(0, 0, new MouseButtonInfo(0, 0)), false);
                }
                var card = (ModelButton) widget(screen, candidate -> candidate instanceof ModelButton model
                        && model.targetModelId().endsWith(action[1]));
                if (card == null) return false;
                boolean currentCard = action[0].equals("current-card");
                if (currentCard && ClientModelManager.getModelContext(card.targetModelId()).isEmpty()) return false;
                click(screen, card);
                if (currentCard) {
                    check(client.gui.screen() == screen, "Pressing the current Public card opened consent or left the picker");
                } else {
                    check(client.gui.screen() == screen || client.gui.screen() instanceof ConfirmScreen,
                            "Model card did not act directly from the picker");
                }
            }
            case "textures" -> {
                check(screen instanceof MaidModelScreen, "Expected the maid picker with the applied model");
                var button = widget(screen, buttonKey(TEXTURE));
                if (button == null) return false;
                var search = screen.children().stream().filter(EditBox.class::isInstance)
                        .map(EditBox.class::cast).findFirst().orElseThrow();
                check(button.getX() + button.getWidth() <= search.getX(), "Texture button was not in the left panel");
                click(screen, button);
                check(client.gui.screen() instanceof ModernPlayerTextureScreen, "Left texture button did not open the current look");
                var textures = (ModernPlayerTextureScreen) client.gui.screen();
                check(ClientModelCatalog.displayPath(textures.modelId).equals(action[1])
                                && textures.currentTextureName().equals(action[2]),
                        "Texture screen opened for a look other than the applied model and texture");
                if (textures.modelId.startsWith("showcase:")) {
                    check(!ClientModelManager.getModelAssemblyMap().containsKey(textures.modelId),
                            "The approved runtime unexpectedly resolved as a model catalog card");
                }
                check(widget(textures, buttonKey(PREFIX + "apply"), false) == null
                                && widget(textures, buttonKey(PREFIX + "share"), false) == null,
                        "Texture picker still showed a separate Apply or Share action");
            }
            case "texture" -> {
                check(screen instanceof ModernPlayerTextureScreen, "Expected the current model's texture grid");
                ScenarioClient.chooseTexture((ModernPlayerTextureScreen) screen, action[1]);
            }
            case "texture-back" -> {
                check(screen instanceof ModernPlayerTextureScreen, "Expected the current model's texture grid before Back");
                click(screen, requiredWidget(screen, DONE));
                check(client.gui.screen() instanceof MaidModelScreen, "Texture Back did not return to the picker");
            }
            case "refresh-models" -> {
                check(screen instanceof MaidModelScreen, "Expected the maid picker before refreshing models");
                click(screen, requiredWidget(screen, "gui.openysm_showcase.refresh_models"));
            }
            case "mode" -> {
                check(screen instanceof MaidModelScreen, "Expected mode controls on the real maid picker");
                var button = widget(screen, buttonKey(PREFIX + "mode." + action[1]));
                if (button == null) return false;
                click(screen, button);
            }
            case "focus" -> {
                check(screen == null, "Expected the world before capturing mouse input");
                if (!client.isWindowActive()) {
                    glfwFocusWindow(client.getWindow().handle());
                    return false;
                }
                // Returning to the world while Xvfb focused the other client could not grab the mouse.
                client.mouseHandler.grabMouse();
                check(client.mouseHandler.isMouseGrabbed(), "Focused world did not capture mouse input");
            }
            case "aim" -> {
                check(screen == null, "Aiming requires the world camera");
                int index = Integer.parseInt(action[1]);
                if (index < 0) {
                    if (maids[0] == null || maids[1] == null) return false;
                    // Aim through the gap so both maids keep submitting fresh world frames.
                    var gap = maids[0].position().lerp(maids[1].position(), 0.5).add(0, 0.6, 0);
                    client.player.lookAt(EntityAnchorArgument.Anchor.EYES, gap);
                    ((MaidPickingInvoker) client).showcase$pick(1.0f);
                    check(!(client.hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof EntityMaid),
                            "Crosshair ray through the gap still hit a maid");
                    break;
                }
                var maid = maids[index];
                if (maid == null) return false;
                client.player.lookAt(EntityAnchorArgument.Anchor.EYES, maid.position().add(0, maid.getBbHeight() * 0.6, 0));
                ((MaidPickingInvoker) client).showcase$pick(1.0f);
                check(client.hitResult instanceof EntityHitResult hit && hit.getEntity() == maid,
                        "Vanilla crosshair ray missed maid " + index + ": " + client.hitResult);
            }
            case "sneak" -> key(client, GLFW_KEY_LEFT_SHIFT,
                    action[1].equals("on") ? GLFW_PRESS : GLFW_RELEASE, action[1].equals("on") ? GLFW_MOD_SHIFT : 0);
            case "roulette-layout" -> {
                check(screen == null, "Expected the world before switching wheel layouts");
                GeneralConfig.ROULETTE_MODE.set(GeneralConfig.RouletteMode.valueOf(action[1]));
                GeneralConfig.ROULETTE_SETTINGS_MODE.set(GeneralConfig.RouletteSettingsMode.MODERN);
            }
            case "roulette" -> {
                check(screen == null && client.isWindowActive() && client.mouseHandler.isMouseGrabbed()
                        && client.player.isShiftKeyDown(), "Expected focused world input with sneak held before Z");
                int outcome = Integer.parseInt(action[1]);
                var maid = maids[Math.abs(outcome) - 1];
                ((MaidPickingInvoker) client).showcase$pick(1.0f);
                check(client.hitResult instanceof EntityHitResult hit && hit.getEntity() == maid, "Z would target the wrong entity");
                key(client, GLFW_KEY_Z, GLFW_PRESS, GLFW_MOD_SHIFT);
                key(client, GLFW_KEY_Z, GLFW_RELEASE, GLFW_MOD_SHIFT);
                var opened = client.gui.screen();
                if (outcome > 0) {
                    boolean expectedWheel = GeneralConfig.effectiveModernRoulette()
                            ? opened instanceof ModernAnimationRouletteScreen : opened instanceof AnimationRouletteScreen;
                    check(expectedWheel && wheelTarget(opened) == maid, "Sneak + Z did not open the targeted maid wheel: " + opened);
                } else {
                    check(wheelTarget(opened) != maid, "Non-owner opened the targeted maid wheel");
                    if (opened != null) opened.onClose();
                }
            }
            case "wheel" -> {
                check(screen instanceof ModernAnimationRouletteScreen, "Expected the modern wheel opened by Z");
                int x = screen.width / 2;
                int y = screen.height / 2;
                switch (action[1]) {
                    case "action" -> clickAt(screen, x + 70, y);
                    case "gear" -> {
                        clickAt(screen, x + 34, y);
                        check(client.gui.screen() instanceof ModelSettingsScreen, "Wheel gear did not open model settings");
                    }
                    case "lock" -> clickAt(screen, x, y);
                    default -> throw new IllegalStateException("Unknown wheel fixture action " + action[1]);
                }
            }
            case "settings-radio" -> {
                check(screen instanceof ModelSettingsScreen, "Expected authored model settings");
                var maid = maids[0];
                var target = ShowcaseMaidClient.bind(maid);
                check(target != null && target.animatable() != null, "Missing actual maid settings target");
                var entity = target.animatable();
                var button = entity.getModelAssembly().getModelData().getModelProperties().getExtraAnimationButtons().get("fixture_pose");
                var radio = (org.openysm.showcase.resource.models.forms.RadioConfig) button.getConfigForms()[1];
                int choice = action[1].equals("cobalt") ? 1 : 0;
                org.openysm.showcase.internal.gui.molang.MolangOption.executeForm(entity, button.getId(), 1, radio, choice,
                        radio.getLabels().getValueAt(choice));
                click(screen, requiredWidget(screen, DONE));
            }
            case "settings-edit" -> {
                check(screen instanceof ModelSettingsScreen, "Expected settings opened by the wheel gear");
                var row = ((List<?>) field(OptionScreen.class, screen, "activeRows")).stream()
                        .filter(BooleanOptionRow.class::isInstance).map(BooleanOptionRow.class::cast).findFirst().orElseThrow();
                clickAt(screen, row.getX() + row.getWidth() - 16, row.getY() + row.getHeight() / 2.0);
                click(screen, requiredWidget(screen, "gui.openysm_showcase.config.done"));
                check(client.gui.screen() instanceof ModernAnimationRouletteScreen, "Settings Done lost the targeted wheel");
            }
            case "player-public" -> ShowcaseClient.setMode(LookProtocol.Mode.PUBLIC);
            case "player-local" -> ShowcaseClient.setMode(LookProtocol.Mode.LOCAL);
            case "player-select" -> {
                var model = ClientModelManager.getModelAssemblyMap().keySet().stream()
                        .filter(id -> id.endsWith(action[1])).findFirst().orElseThrow();
                check(ShowcaseClient.select(model, "surface"), "The regular player publisher did not handle the card");
            }
            case "reselect-player-look" -> {
                var maid = maids[1];
                if (maid == null) return false;
                var target = ShowcaseMaidClient.bind(maid);
                String model = ClientModelCatalog.localKey("maid-b");
                String sourceHash = ClientModelManager.localShowcaseSourceHash(model);
                check(target != null && sourceHash != null && target.usePlayerLook(model, "surface", sourceHash) > 0,
                        "The approved player reference could not be reapplied");
            }
            case "reject-look" -> {
                var maid = maids[1];
                check(maid != null, "Expected a tracked maid for the invalid reference test");
                ClientPlayNetworking.send(new LookProtocol.ToServer(new LookProtocol.MaidSelect(
                        8000, maid.getId(), maid.getUUID(), LookProtocol.MaidAction.PLAYER_LOOK, action[1], "surface")));
            }
            case "world" -> client.gui.setScreen(null);
            case "escape" -> {
                check(screen != null, "Escape expected an open screen");
                key(client, GLFW_KEY_ESCAPE, GLFW_PRESS, 0);
                key(client, GLFW_KEY_ESCAPE, GLFW_RELEASE, 0);
            }
            case "admin-home" -> {
                client.gui.setScreen(new PlayerModelScreen());
                var home = client.gui.screen();
                click(home, requiredWidget(home, SHOWCASE + "admin.title"));
                check(client.gui.screen().getClass().getSimpleName().equals("ShowcaseAdminScreen"),
                        "Home did not open server management");
            }
            case "admin-open-limits" -> {
                check(screen != null && screen.getClass().getSimpleName().equals("ShowcaseAdminScreen"),
                        "Expected server management before settings");
                var button = widget(screen, buttonKey(SHOWCASE + "limits.title"));
                if (button == null) return false;
                click(screen, button);
                check(client.gui.screen().getClass().getSimpleName().equals("ShowcaseLimitsScreen"),
                        "Server management did not open settings");
            }
            case "admin-persist" -> {
                check(screen != null && screen.getClass().getSimpleName().equals("ShowcaseLimitsScreen"), "Expected server settings");
                var cycle = (CycleButton<?>) screen.children().stream().filter(CycleButton.class::isInstance)
                        .filter(item -> ((CycleButton<?>) item).getMessage().getContents() instanceof TranslatableContents label
                                && containsLabel(label, SHOWCASE + "limits.persist_actions")).findFirst().orElseThrow();
                boolean expected = Boolean.parseBoolean(action[1]);
                check(cycle.getValue().equals(!expected), "Unexpected initial persistence widget value");
                click(screen, cycle);
                check(cycle.getValue().equals(expected), "Persistence widget failed to change");
                click(screen, requiredWidget(screen, "gui.openysm_showcase.config.save"));
            }
            case "player-preferences" -> {
                ShowcaseClient.setMode(LookProtocol.Mode.LOCAL);
                var model = ClientModelCatalog.localKey("maid-a.ysm");
                if (!ClientModelManager.hasLocalShowcaseSource(model)) return false;
                org.openysm.showcase.client.ClientOnlySelection.save(model, "surface");
            }
            case "look-away" -> client.player.setYRot(180);
            case "overflow-values" -> {
                var maid = maids[0];
                if (maid == null) return false;
                var appearance = APPEARANCES.get(maid.getUUID());
                var current = PLAYBACK.get(maid.getUUID());
                if (appearance == null || current == null) return false;
                Map<String, Object> values = new java.util.LinkedHashMap<>();
                for (int i = 0; i < LookProtocol.MAX_VALUES; i++) values.put("v.fixture_excess_" + i, (float) i);
                ClientPlayNetworking.send(new LookProtocol.ToServer(new LookProtocol.MaidValues(maid.getUUID(),
                        appearance.revision(), values, true)));
                // Same TCP stream. The observer uses the lock change as a barrier for the prior request.
                ClientPlayNetworking.send(new LookProtocol.ToServer(new LookProtocol.MaidAct(maid.getUUID(),
                        appearance.revision(), false, "", 0, !current.playback().locked())));
            }
            case "hold", "stop-held" -> {
                var maid = maids[0];
                if (maid == null) return false;
                var appearance = APPEARANCES.get(maid.getUUID());
                if (appearance == null) return false;
                var target = ShowcaseMaidClient.bind(maid);
                check(target != null, "Expected actual editable target for hold");
                target.play(action[0].equals("hold") ? "extra1" : "");
            }
            case "admin-default" -> {
                check(screen != null && screen.getClass().getSimpleName().equals("ShowcaseLimitsScreen"),
                        "Expected the real server settings screen");
                var mode = LookProtocol.Mode.valueOf(action[1]);
                var cycle = (CycleButton<?>) screen.children().stream().filter(CycleButton.class::isInstance)
                        .filter(item -> ((CycleButton<?>) item).getMessage().getContents() instanceof TranslatableContents label
                                && containsLabel(label, SHOWCASE + "limits.default_maid_mode")).findFirst().orElseThrow();
                for (int i = 0; i < LookProtocol.Mode.values().length && cycle.getValue() != mode; i++) click(screen, cycle);
                check(cycle.getValue() == mode, "Could not choose maid default " + mode);
                click(screen, requiredWidget(screen, "gui.openysm_showcase.config.save"));
            }
            case "picker-back" -> {
                check(screen instanceof MaidModelScreen, "Expected the maid picker before Back");
                click(screen, requiredWidget(screen, "gui.back"));
                if (action[1].equals("world")) check(client.gui.screen() == null, "Out-of-reach picker did not close to world");
            }
            case "confirm", "cancel" -> {
                if (!(screen instanceof ConfirmScreen)) return false;
                click(screen, requiredWidget(screen, action[0].equals("confirm") ? SHOWCASE + "mode.public" : "gui.cancel"));
                check(client.gui.screen() instanceof MaidModelScreen, "Consent did not return to the maid picker");
            }
            case "window" -> client.getWindow().setWindowed(Integer.parseInt(action[1]), Integer.parseInt(action[2]));
            case "close-native" -> {
                if (!(screen instanceof AbstractMaidContainerGui<?> panel)) return false;
                check(panel.getMaid() == maids[Integer.parseInt(action[1])], "Back reopened a different native maid menu");
                panel.onClose();
            }
            case "deny-mode", "deny-action" -> {
                var maid = maids[Integer.parseInt(action[1])];
                if (maid == null) return false;
                check(!ShowcaseMaidClient.canEdit(maid) && client.player.distanceToSqr(maid) < 25,
                        "Expected an in-range ordinary cross-owner viewer");
                if (action[0].equals("deny-mode")) {
                    ClientPlayNetworking.send(new LookProtocol.ToServer(new LookProtocol.MaidSelect(90_001,
                            maid.getId(), maid.getUUID(), LookProtocol.MaidAction.VANILLA, "", "")));
                } else {
                    var appearance = APPEARANCES.get(maid.getUUID());
                    check(appearance != null && appearance.mode() == LookProtocol.Mode.PUBLIC,
                            "Need the actual Public revision for non-owner action probe");
                    ClientPlayNetworking.send(new LookProtocol.ToServer(new LookProtocol.MaidAct(maid.getUUID(),
                            appearance.revision(), true, "extra2", 40, true)));
                }
            }
            case "deny-texture", "stale-texture" -> {
                var maid = maids[Integer.parseInt(action[1])];
                if (maid == null) return false;
                boolean stale = action[0].equals("stale-texture");
                check(ShowcaseMaidClient.canEdit(maid) == stale && client.player.distanceToSqr(maid) < 25,
                        "Texture probe must be sent in range by the intended owner or ordinary observer");
                var appearance = APPEARANCES.get(maid.getUUID());
                check(appearance != null && appearance.mode() == LookProtocol.Mode.PUBLIC
                                && !appearance.texture().equals(action[2]),
                        "Texture probe needs the confirmed Public appearance and a different texture");
                long revision = appearance.revision();
                if (stale) {
                    revision = Long.parseLong(action[3]);
                    check(revision > 0 && revision != appearance.revision(), "Texture probe needs an earlier Public revision");
                }
                ClientPlayNetworking.send(new LookProtocol.ToServer(new LookProtocol.MaidTexture(90_002,
                        maid.getUUID(), revision, action[2])));
            }
            case "screenshot" -> Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
                try (image) {
                    image.writeToFile(Signals.path("maid-" + action[1] + ".png"));
                } catch (java.io.IOException error) {
                    throw new java.io.UncheckedIOException(error);
                }
            });
            default -> throw new IllegalStateException("Unknown maid fixture action " + action[0]);
        }
        return true;
    }

    private static Object wheelTarget(Screen screen) {
        Class<?> layout = screen instanceof ModernAnimationRouletteScreen ? ModernAnimationRouletteScreen.class
                : screen instanceof AnimationRouletteScreen ? AnimationRouletteScreen.class : null;
        return layout == null ? null : ((org.openysm.showcase.geckolib3.core.AnimatableEntity<?>)
                field(layout, screen, "animatableModel")).getEntity();
    }

    private static void key(Minecraft client, int key, int action, int modifiers) {
        ((MaidKeyboardInvoker) client.keyboardHandler).showcase$press(client.getWindow().handle(), action,
                new KeyEvent(key, glfwGetKeyScancode(key), modifiers));
    }

    private static boolean containsLabel(TranslatableContents label, String key) {
        if (label.getKey().equals(key)) return true;
        for (Object arg : label.getArgs()) {
            if (arg instanceof net.minecraft.network.chat.Component component
                    && component.getContents() instanceof TranslatableContents nested && containsLabel(nested, key)) return true;
        }
        return false;
    }

    private static AbstractWidget requiredWidget(Screen screen, String key) {
        var button = widget(screen, buttonKey(key));
        check(button != null, "Missing active button " + key + " on " + screen.getClass().getSimpleName());
        return button;
    }

    private static Object field(Class<?> type, Object instance, String name) {
        try {
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(instance);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Missing verified native field " + name, error);
        }
    }

    private static Predicate<AbstractWidget> buttonKey(String key) {
        return button -> button.getMessage().getContents() instanceof TranslatableContents text && text.getKey().equals(key);
    }

    private static AbstractWidget widget(Screen screen, Predicate<AbstractWidget> matches) {
        return widget(screen, matches, true);
    }

    private static AbstractWidget widget(Screen screen, Predicate<AbstractWidget> matches, boolean active) {
        return screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                .filter(button -> button.visible && (!active || button.active) && matches.test(button)).findFirst().orElse(null);
    }

    private static void click(Screen screen, AbstractWidget button) {
        check(button.active && button.visible, "Inactive widget " + button.getMessage().getString());
        clickAt(screen, button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0);
    }

    private static void clickAt(Screen screen, double x, double y) {
        var event = new MouseButtonEvent(x, y, new MouseButtonInfo(0, 0));
        check(screen.mouseClicked(event, false), "Screen " + screen.getClass().getSimpleName()
                + " did not consume click at (" + x + ", " + y + ")");
        screen.mouseReleased(event);
    }

    private static void check(boolean condition, String detail) {
        if (!condition) throw new IllegalStateException(detail);
    }
}
