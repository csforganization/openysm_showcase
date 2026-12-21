package org.openysm.showcase.publication.test;

import com.mojang.blaze3d.platform.InputConstants;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.ProjectileCapability;
import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.capability.VehicleCapability;
import org.openysm.showcase.client.entity.GeoEntity;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.ClientOnlySelection;
import org.openysm.showcase.client.gui.button.ModelButton;
import org.openysm.showcase.client.gui.button.ModIconButton;
import org.openysm.showcase.client.gui.button.PackIconButton;
import org.openysm.showcase.client.gui.PlayerModelScreen;
import org.openysm.showcase.client.gui.ShowcaseAdminScreen;
import org.openysm.showcase.client.gui.ShowcaseModeScreen;
import org.openysm.showcase.client.input.AnimationRouletteKey;
import org.openysm.showcase.config.ExtraPlayerRenderConfig;
import org.openysm.showcase.internal.gui.ModernPlayerTextureScreen;
import org.openysm.showcase.internal.gui.OptionScreen;
import org.openysm.showcase.internal.gui.components.TextureGrid;
import org.openysm.showcase.publication.test.mixin.ModelMenuTooltipAccessor;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.publication.client.ShowcaseModels;
import java.util.List;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;

import static org.openysm.showcase.publication.test.WireTap.boneScale;

/** Inputs use the same controller as the production UI. Direct requests exercise server checks. */
public final class ScenarioClient implements ClientModInitializer {
    private static final String MODEL_PATH = System.getProperty("showcase.test.actionModel", "showcase-fixture");
    private static final String MODEL = ClientModelCatalog.localKey(MODEL_PATH);
    private static final String IMPORTED_MODEL = ClientModelCatalog.localKey(
            System.getProperty("showcase.test.model", MODEL_PATH + ".ysm"));
    private static final String SHARED_MODEL = ClientModelCatalog.localKey("showcase-shared");
    private static final String SETTINGS_MODEL = ClientModelCatalog.localKey("settings-fixture");
    private static final List<String> STRESS_PUBLISHERS = List.of("Publisher", "LoadA", "LoadB", "LoadC");
    private static final List<UUID> STRESS_IDS = STRESS_PUBLISHERS.stream().map(UUIDUtil::createOfflinePlayerUUID).toList();
    private static final String TEXTURE = "surface";
    private static String wing = "";
    private static int shoulderColor, shoulderDraws;

    public static void wingOutline(String path, net.minecraft.client.renderer.entity.state.AvatarRenderState state, int color) {
        wing = path + ":" + state.outlineColor + ":" + color;
    }

    public static void shoulderOutline(int color) {
        shoulderColor = color;
        shoulderDraws++;
    }
    private static final String LOOK_MENU = "gui.openysm_showcase.showcase.";
    private static final String ADMIN_BUTTON = LOOK_MENU + "admin.title";
    private static final String LIMITS_TITLE = LOOK_MENU + "limits.title";
    private static final String LIMITS_DEFAULT_MODE = LOOK_MENU + "limits.default_mode";
    private static final String LIMITS_BOT_MODE = LOOK_MENU + "limits.default_bot_mode";
    private static final String LIMITS_EXPIRY = LOOK_MENU + "limits.public_look_expiry";
    private static final String LIMITS_MAID_EXPIRY = LOOK_MENU + "limits.maid_death_look_expiry";
    private static final String LIMITS_SAVE = "gui.openysm_showcase.config.save";
    private static final List<String> LIMITS_FIELDS = List.of("size", "uploads_global", "upload_window",
            "pulls_client", "pulls_global");
    private static final UUID PUBLISHER = UUIDUtil.createOfflinePlayerUUID("Publisher");
    private static final UUID VIEWER_A = UUIDUtil.createOfflinePlayerUUID("ViewerA");
    private static final UUID VIEWER_B = UUIDUtil.createOfflinePlayerUUID("ViewerB");
    private static final java.util.concurrent.atomic.AtomicLong ADMIN_REQUESTS = new java.util.concurrent.atomic.AtomicLong();
    private String role;
    private boolean stress;
    private final boolean experience = Boolean.getBoolean("showcase.test.experience");
    private final boolean modelMotion = Boolean.getBoolean("showcase.test.modelMotion");
    private String importedAction = "";
    private int pendingRestoreTicks;
    private int pendingSourceTicks;
    private String pendingSourceTexture = "";
    private String pendingSourcePhase = "";
    private String firstPendingModel = "";
    private int stopAfterInspectionPull = -1;
    private long inspectionProbeId;
    private String lastAction = "";
    private String lastState = "";
    private long managerProbeId;
    private int forwardTicks;
    private boolean forwardConsumed;
    private ServerData reconnectTarget;
    private ClientPacketListener lastConnection;
    private int connections;
    private LocalPlayer lastPlayer;
    private int playerInstances;
    private PlayerModelScreen adminHome;

    @Override
    public void onInitializeClient() {
        role = System.getProperty("showcase.test.role");
        stress = System.getProperty("showcase.test.roles", "").contains("LoadA");
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (forwardTicks > 0) client.options.keyUp.setDown(true);
        });
        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
    }

    private void onTick(Minecraft client) {
        if (forwardTicks > 0) {
            forwardConsumed |= client.player != null && client.player.input.keyPresses.forward();
            if (--forwardTicks == 0) client.options.keyUp.setDown(false);
        }
        // The harness waits for the server to release the old slot before requesting a connection.
        if (reconnectTarget != null && client.level == null && client.getConnection() == null
                && Signals.read("settings-reconnect-" + role).equals(lastAction)) {
            var server = reconnectTarget;
            reconnectTarget = null;
            ConnectScreen.startConnecting(new TitleScreen(), client, ServerAddress.parseString(server.ip), server, false, null);
        }
        var policy = ShowcaseClient.policy();
        var connection = client.getConnection();
        if (client.player == null || client.level == null || connection == null) return;
        if (lastConnection != connection) {
            lastConnection = connection;
            connections++;
            pendingRestoreTicks = pendingSourceTicks = 0;
            pendingSourceTexture = pendingSourcePhase = firstPendingModel = "";
        }
        if (policy == null) return;
        if (client.player != lastPlayer) {
            lastPlayer = client.player;
            playerInstances++;
        }
        String action = Signals.read("action-" + role);
        if (!action.isEmpty() && !action.equals(lastAction)
                && (!action.startsWith("experience-respawn ") || canRespawn(client.gui.screen()))) {
            apply(action.split(" "));
            lastAction = action;
            Signals.write("applied-" + role, action);
            if (client.player == null || client.level == null) return;
        }
        if (stopAfterInspectionPull >= 0 && WireTap.INSPECTION_PULLS.get() > stopAfterInspectionPull) {
            stopAfterInspectionPull = -1;
            click(client.gui.screen(), "gui.back");
        }
        var publisher = ShowcaseClient.appearance(PUBLISHER);
        var remote = ShowcaseClient.remoteAssembly(PUBLISHER);
        var animation = WireTap.animation;
        var publisherInLevel = client.level.getPlayerByUUID(PUBLISHER);
        var publisherCapability = publisherInLevel == null ? null : PlayerCapability.get(publisherInLevel).orElse(null);
        var selfCapability = PlayerCapability.get(client.player).orElse(null);
        var viewerA = ShowcaseClient.appearance(VIEWER_A);
        var viewerAInLevel = client.level.getPlayerByUUID(VIEWER_A);
        var viewerACapability = viewerAInLevel == null ? null : PlayerCapability.get(viewerAInLevel).orElse(null);
        var viewerB = ShowcaseClient.appearance(VIEWER_B);
        var imported = ClientModelManager.hasLocalShowcaseSource(IMPORTED_MODEL)
                ? ClientModelManager.getModelContext(IMPORTED_MODEL).orElse(null) : null;
        var manager = WireTap.manager;
        var acceptedManager = ShowcaseClient.manager();
        var ownWire = WireTap.ownAppearance;
        var failure = WireTap.failure;
        var upload = WireTap.upload;
        var inspectionReply = WireTap.inspection;
        var screen = client.gui.screen();
        var favorites = StarModelsCapability.get(client.player).orElseThrow();
        String modelMenu = "closed";
        long rootCards = 0;
        boolean syntheticLocalFolder = false;
        long settingsCards = 0;
        boolean adminEntry = false;
        if (screen instanceof PlayerModelScreen modelScreen) {
            boolean allPresent = hasModelMenuButton(modelScreen, "gui.openysm_showcase.all_models");
            boolean authPresent = hasModelMenuButton(modelScreen, "gui.openysm_showcase.auth_models");
            modelMenu = allPresent ? (authPresent ? "with-auth" : "without-auth") : "loading";
            rootCards = modelScreen.children().stream().filter(widget -> widget instanceof ModelButton button
                    && (button.targetModelId().equals(MODEL) || button.targetModelId().equals(MODEL_PATH))).count();
            settingsCards = modelScreen.children().stream().filter(widget -> widget instanceof ModelButton button
                    && button.targetModelId().equals(SETTINGS_MODEL)).count();
            var manage = modelWidget(modelScreen, ADMIN_BUTTON).orElse(null);
            adminEntry = manage != null && (manage.visible || manage.active);
            syntheticLocalFolder = modelScreen.children().stream().anyMatch(widget -> widget instanceof PackIconButton pack
                    && pack.packPath().equals("local/"));
        }
        var limits = policy.limits();
        var state = new StringBuilder()
                .append("ready=1\n")
                .append("connections=").append(connections).append('\n')
                .append("serverAddress=").append(client.getCurrentServer() == null ? "" : client.getCurrentServer().ip).append('\n')
                .append("adminEntry=").append(adminEntry).append('\n')
                .append("adminScreen=").append(screen instanceof ShowcaseAdminScreen).append('\n')
                .append("sameAdminHome=").append(adminHome != null && screen == adminHome).append('\n')
                .append("publicConfirm=").append(screen instanceof ConfirmScreen
                        && (hasLabel(screen.getTitle().getContents(), LOOK_MENU + "public.confirm")
                        || hasLabel(screen.getTitle().getContents(), LOOK_MENU + "public.upload_confirm"))).append('\n')
                .append("modelMenu=").append(modelMenu).append('\n')
                .append("modelRootCards=").append(rootCards).append('\n')
                .append("defaultModeDirectoryCard=").append(screen instanceof PlayerModelScreen modelScreen
                        && modelScreen.children().stream().anyMatch(widget -> widget instanceof ModelButton card
                                && card.targetModelId().equals("directory-fixture"))).append('\n')
                .append("refreshCard=").append(screen instanceof PlayerModelScreen modelScreen && modelScreen.children().stream()
                        .anyMatch(widget -> widget instanceof ModelButton button
                                && button.targetModelId().equals(ClientModelCatalog.localKey("refresh-fixture")))).append('\n')
                .append("refreshControlReady=").append(screen instanceof PlayerModelScreen modelScreen
                        && modelWidget(modelScreen, "gui.openysm_showcase.refresh_models").map(widget -> widget.active).orElse(false)).append('\n')
                .append("refreshPickerSource=").append(ClientModelManager.localShowcaseSourceHash(MODEL)).append('\n')
                .append("refreshAppliedSource=").append(selfCapability == null || selfCapability.getModelAssembly() == null
                        ? "" : selfCapability.getModelAssembly().getModelData().getModelHash()).append('\n')
                .append("directoryCardReady=").append(ClientModelManager.isServerDirectoryModel(MODEL_PATH)
                        && !ClientModelManager.isDirectoryModelDeferred(MODEL_PATH)
                        && !ClientModelManager.isModelPending(MODEL_PATH)).append('\n')
                .append("selfAtLocalCard=").append(selfCapability != null && MODEL.equals(selfCapability.getModelId())).append('\n')
                .append("selfModel=").append(selfCapability != null && selfCapability.isModelReady()
                        ? ClientModelCatalog.displayPath(selfCapability.getModelId()) : "").append('\n')
                .append("favoriteLocalCard=").append(ClientModelCatalog.isFavorite(MODEL, false, favorites::containsModel)).append('\n')
                .append("favoriteDirectoryCard=").append(ClientModelCatalog.isFavorite(MODEL_PATH, true, favorites::containsModel)).append('\n')
                .append("favoriteDirectoryFixture=").append(ClientModelCatalog.isFavorite("directory-fixture", true, favorites::containsModel)).append('\n')
                .append("syntheticLocalFolder=").append(syntheticLocalFolder).append('\n')
                .append("modelCollisionSafe=").append(!ClientModelManager.hasLocalShowcaseSource(MODEL_PATH)
                        && ClientModelManager.hasLocalShowcaseSource(MODEL)).append('\n')
                .append("dimension=").append(client.level.dimension().identifier()).append('\n')
                .append("inLevel=").append(client.level.players().stream().anyMatch(p -> p.getUUID().equals(PUBLISHER))).append('\n')
                .append("localSource=").append(ClientModelManager.hasLocalShowcaseSource(MODEL)).append('\n')
                .append("oldDataModel=").append(ClientModelManager.hasLocalShowcaseSource(ClientModelCatalog.localKey("old-data-model"))).append('\n')
                .append("importedModelReady=").append(imported != null && !imported.getAnimationBundle()
                        .getTextures().getKeys().isEmpty()).append('\n')
                .append("clientMode=").append(ShowcaseClient.mode()).append('\n')
                .append("selfWireMode=").append(ownWire == null ? "" : ownWire.mode()).append('\n')
                .append("selfWireKind=").append(ownWire == null ? "" : ownWire.kind()).append('\n')
                .append("protocolGeneration=").append(LookProtocol.VERSION).append('\n')
                .append("retainedLocalChoice=").append(MODEL.equals(ClientOnlySelection.resolveLocalModelId(true))
                        && TEXTURE.equals(ClientOnlySelection.getTextureId())).append('\n')
                .append("selfTexture=").append(selfCapability != null && selfCapability.isModelReady()
                        ? selfCapability.getCurrentTextureName() : "").append('\n')
                .append("settingsSource=").append(ClientModelManager.hasLocalShowcaseSource(SETTINGS_MODEL)).append('\n')
                .append("retiredClientModel=").append(ClientModelManager.hasLocalShowcaseSource(
                        ClientModelCatalog.localKey("retired-client-fixture"))).append('\n')
                .append("settingsCards=").append(settingsCards).append('\n')
                .append("settingsTexture=").append(selfCapability != null && selfCapability.isModelReady()
                        && SETTINGS_MODEL.equals(selfCapability.getModelId()) ? selfCapability.getCurrentTextureName() : "").append('\n')
                .append("clientStatus=").append(ShowcaseClient.status()).append('\n')
                .append("selfVanilla=").append(ShowcaseClient.isLocalVanilla()).append('\n')
                .append("clock=").append(client.level.getLevelData().getGameTime()).append('\n')
                .append("publisherInvisible=").append(publisherInLevel != null && publisherInLevel.isInvisibleTo(client.player)).append('\n')
                .append("actionReady=").append(selfCapability != null && selfCapability.getModelAssembly() != null
                        && selfCapability.getAnimation("extra0") != null).append('\n')
                .append("actionSeek=").append(WireTap.REMOTE_ACTION_SEEK.get()).append('\n')
                .append("expiredSeeks=").append(WireTap.EXPIRED_ACTION_SEEKS.get()).append('\n')
                .append("publisherModelReady=").append(publisherCapability != null
                        && publisherCapability.getModelAssembly() != null && publisherCapability.isModelReady()).append('\n')
                .append("publisherRendered=").append(publisherCapability != null && publisherCapability.hasTransientModel()).append('\n')
                .append("publisherSwitching=").append(publisherCapability != null && publisherCapability.isModelSwitching()).append('\n')
                .append("publisherHoldComplete=").append(publisherCapability != null && publisherCapability.selectedHoldComplete()).append('\n')
                .append("publisherSelectedAction=").append(publisherCapability == null ? "" : publisherCapability.getSelectedModelId()).append('\n')
                .append("forwardConsumed=").append(forwardConsumed).append('\n')
                .append("publisherBoundModel=").append(publisherCapability == null ? "" : publisherCapability.getModelId()).append('\n')
                .append("publisherForm=").append(WireTap.playerForm == null ? "" : WireTap.playerForm.form().input()).append('\n')
                .append("publisherSavedRadio=").append(publisher == null ? "" : publisher.values().get("v.fixture_radio")).append('\n')
                .append("persistActions=").append(limits.persistActions()).append('\n')
                .append("operator=").append(policy.operator()).append('\n')
                .append("serverScope=").append(policy.serverScope()).append('\n')
                .append("maxPacked=").append(limits.packedLimit()).append('\n')
                .append("maxUploadBytes=").append(limits.maxUploadBytes()).append('\n')
                .append("uploadsAllowed=").append(limits.uploads()).append('\n')
                .append("uploadsGlobal=").append(limits.uploadsGlobal()).append('\n')
                .append("uploadWindow=").append(limits.uploadWindow()).append('\n')
                .append("pullsPerClient=").append(limits.pullsPerClient()).append('\n')
                .append("pullsGlobal=").append(limits.pullsGlobal()).append('\n')
                .append("defaultModel=").append(policy.defaultModel()).append('\n')
                .append("defaultTexture=").append(policy.defaultTexture()).append('\n')
                .append("policyDefaultMode=").append(policy.defaultMode()).append('\n')
                .append("policyDefaultMaidMode=").append(policy.defaultMaidMode()).append('\n')
                .append("publicSelects=").append(WireTap.PUBLIC_SELECTS.get()).append('\n')
                .append("offers=").append(WireTap.OFFERS.get()).append('\n')
                .append("up=").append(WireTap.UP_BYTES.get()).append('\n')
                .append("pulls=").append(WireTap.PULLS.get()).append('\n')
                .append("down=").append(WireTap.DOWN_BYTES.get()).append('\n')
                .append("firstBody=").append(WireTap.FIRST_BODY_MILLIS.get()).append('\n')
                .append("lastBody=").append(WireTap.LAST_BODY_MILLIS.get()).append('\n')
                .append("pages=").append(WireTap.PAGES.get()).append('\n')
                .append("managerProbeId=").append(managerProbeId).append('\n')
                .append("managerWireId=").append(manager == null ? 0 : manager.requestId()).append('\n')
                .append("managerAcceptedId=").append(acceptedManager == null ? 0 : acceptedManager.requestId()).append('\n')
                .append("managerAcceptedPage=").append(acceptedManager == null ? -1 : acceptedManager.page()).append('\n')
                .append("rows=").append(manager == null ? "0" : manager.rows().size()).append('\n')
                .append("managerStatus=").append(manager == null ? "" : manager.status()).append('\n')
                .append("managerDefaultMode=").append(manager == null ? "" : manager.defaultMode()).append('\n')
                .append("inspectionProbeId=").append(inspectionProbeId).append('\n')
                .append("inspectionWireId=").append(inspectionReply == null ? 0 : inspectionReply.requestId()).append('\n')
                .append("inspectionWireStatus=").append(inspectionReply == null ? "" : inspectionReply.status()).append('\n')
                .append("inspectionWireLook=").append(inspectionReply != null && inspectionReply.look() != null).append('\n')
                .append("roster=").append(acceptedManager == null ? "" : acceptedManager.rows().stream().map(row ->
                        row.name() + ":" + row.online() + ":" + row.kind() + ":" + row.model())
                        .collect(java.util.stream.Collectors.joining(","))).append('\n')
                .append("managerCustomRevision=").append(manager == null ? 0 : manager.rows().stream()
                        .filter(row -> row.player().equals(PUBLISHER) && row.kind() == LookProtocol.Kind.CUSTOM)
                        .mapToLong(LookProtocol.Row::revision).findFirst().orElse(0)).append('\n')
                .append("failedId=").append(failure == null ? "0" : failure.id()).append('\n')
                .append("failedStatus=").append(failure == null ? "" : failure.status()).append('\n')
                .append("uploadStatus=").append(upload == null ? "" : upload.status()).append('\n')
                .append("cancelParts=").append(WireTap.CANCELLATION_PARTS.get()).append('\n')
                .append("parityEntry=").append(animation == null ? Float.NaN : animation.entry()).append('\n')
                .append("parityExit=").append(animation == null ? Float.NaN : animation.exit()).append('\n')
                .append("parityRunning=").append(animation == null ? Float.NaN : animation.running()).append('\n')
                .append("parityTimeline=").append(animation == null ? Float.NaN : animation.timeline()).append('\n')
                .append("parityNextUnit=").append(animation == null ? Float.NaN : animation.nextUnit()).append('\n')
                .append("paritySync=").append(animation == null ? Float.NaN : animation.sync()).append('\n')
                .append("parityParticle=").append(animation != null && animation.particle()).append('\n')
                .append("localPlayerTick=").append(client.player.tickCount).append('\n')
                .append("parityRadio=").append(animation == null ? "" : animation.radio()).append('\n')
                .append("wingOutline=").append(wing).append('\n')
                .append("shoulderDraws=").append(shoulderDraws).append('\n')
                .append("shoulderColor=").append(shoulderColor).append('\n')
                .append("parityOutfit=").append(outfitScale(publisherCapability)).append('\n')
                .append("parityMath=").append(boneScale(publisherCapability, "fixture_curve")).append(',')
                .append(boneScale(publisherCapability, "fixture_alias")).append(',')
                .append(boneScale(publisherCapability, "fixture_fixed")).append(',')
                .append(boneScale(publisherCapability, "fixture_dice")).append(',')
                .append(boneScale(publisherCapability, "fixture_angle")).append('\n')
                .append("parityChildScale=").append(boneScale(publisherCapability, "fixture_child_pose")).append('\n')
                .append("parityDottedRootScale=").append(boneScale(publisherCapability, "fixture_dotted_root_pose")).append('\n')
                .append("parityGrandchildScale=").append(boneScale(publisherCapability, "fixture_grandchild_pose")).append('\n')
                .append("parityParallelChildScale=").append(boneScale(publisherCapability, "fixture_parallel_child_pose")).append('\n')
                .append("parityHold=").append(selectedHoldClip(publisherCapability)).append('\n')
                .append("paritySounds=").append(WireTap.CUSTOM_SOUNDS.get()).append('\n')
                .append("parityVehicle=").append(remote != null && remote.getVehicleModels()
                        .containsKey(Identifier.withDefaultNamespace("minecart"))).append('\n')
                .append("parityProjectile=").append(remote != null && remote.getProjectileModels()
                        .containsKey(Identifier.withDefaultNamespace("arrow"))).append('\n')
                .append("parityWidth=").append(remote == null ? 0 : remote.getModelData().getModelProperties().getWidthScale()).append('\n')
                .append("parityHeight=").append(remote == null ? 0 : remote.getModelData().getModelProperties().getHeightScale()).append('\n');
        if (modelMotion && publisherCapability != null) {
            var tracker = publisherCapability.getPositionTracker();
            state.append("motionHealth=").append(publisherCapability.isLocalPlayerModel()
                            ? publisherInLevel.getHealth() : tracker.getHealth()).append('\n')
                    .append("motionMaxHealth=").append(publisherCapability.isLocalPlayerModel()
                            ? publisherInLevel.getMaxHealth() : tracker.getMaxHealth()).append('\n')
                    .append("motionRequested=").append(importedAction).append('\n')
                    .append("motionLocked=").append(org.openysm.showcase.client.event.AnimationLockEvent.isLocked()).append('\n')
                    .append("motionRoaming=").append(publisher == null ? null : publisher.values().get("v.roaming.fixture_motion"))
                    .append('\n');
            var pose = WireTap.motion;
            if (pose != null) state.append("motionLastAction=").append(pose.lastAction())
                    .append("\nmotionGraph=").append(pose.graph()).append('\n')
                    .append("motionAction=").append(pose.action()).append('\n')
                    .append("motionMain=").append(pose.main()).append('\n')
                    .append("motionSwing=").append(pose.swing()).append('\n')
                    .append("motionGroundSpeed=").append(pose.groundSpeed()).append('\n')
                    .append("motionOnGround=").append(publisherCapability.getEntity().onGround()).append('\n')
                    .append("motionX=").append(publisherCapability.getEntity().getX()).append('\n')
                    .append("motionStrafe=").append(publisherCapability.isLocalPlayerModel()
                            ? publisherCapability.getEntity().xxa : tracker.getStrafeInput()).append('\n')
                    .append("motionForward=").append(publisherCapability.isLocalPlayerModel()
                            ? publisherCapability.getEntity().zza : tracker.getForwardInput()).append('\n');
        }
        appendAttachments(state, client, remote);
        state.append("publisherAssembly=").append(remote != null).append('\n')
                .append("viewerARenderedTexture=").append(viewerACapability != null && viewerACapability.isModelReady()
                        && viewerACapability.hasTransientModel() && viewerA != null
                        && viewerACapability.getModelId().equals("showcase:" + viewerA.sha256())
                        ? viewerACapability.getCurrentTextureName() : "").append('\n')
                .append("viewerBAssembly=").append(ShowcaseClient.remoteAssembly(VIEWER_B) != null).append('\n');
        if (publisherCapability != null) {
            state.append("publisherFlying=").append(publisherCapability.getPositionTracker().isFlying()).append('\n');
        }
        appendAppearance(state, "publisher", publisher);
        appendAppearance(state, "viewerA", viewerA);
        appendAppearance(state, "viewerB", viewerB);
        appendInspection(state, screen);
        WireTap.appendCutover(state);
        if (isLimitsScreen(screen)) {
            var defaultMode = limitsMode(screen);
            state.append("limitsViewport=").append(screen.width).append('x').append(screen.height).append('\n')
                    .append("limitsDefaultMode=").append(defaultMode.getValue()).append('\n')
                    .append("limitsBotMode=").append(limitsCycle(screen, LIMITS_BOT_MODE).getValue()).append('\n')
                    .append("limitsModeActive=").append(defaultMode.active).append('\n')
                    .append("limitsInputs=").append(String.join(",", limitsFields(screen).stream().map(EditBox::getValue).toList())).append('\n')
                    .append("limitsExpiryDays=").append(limitsExpiry(screen, LIMITS_EXPIRY).getValue()).append('\n')
                    .append("limitsMaidExpiryDays=").append(limitsExpiry(screen, LIMITS_MAID_EXPIRY).getValue()).append('\n')
                    .append("limitsUploads=").append(limitsToggle(screen).getValue()).append('\n')
                    .append("limitsSaveActive=").append(modelWidget(screen, LIMITS_SAVE).orElseThrow().active).append('\n');
        }
        if (experience) {
            var draw = WireTap.world;
            state.append("publisherEntityInView=").append(publisherInLevel != null && !publisherInLevel.isRemoved()).append('\n')
                    .append("viewerYaw=").append(client.player.getYRot()).append('\n')
                    .append("publisherAssemblyIdentity=").append(remote == null ? 0 : System.identityHashCode(remote)).append('\n');
            if (draw != null) {
                state.append("worldDrawCurrent=").append(draw.entity() == publisherInLevel && draw.viewer() == client.player).append('\n')
                        .append("worldDrawInstance=").append(draw.instance()).append('\n')
                        .append("worldDrawCount=").append(draw.submissions()).append('\n')
                        .append("worldDrawModel=").append(draw.model()).append('\n')
                        .append("worldDrawTexture=").append(draw.texture()).append('\n')
                        .append("worldDrawFirstModel=").append(draw.firstModel()).append('\n')
                        .append("worldDrawMismatches=").append(draw.mismatches()).append('\n')
                        .append("worldDrawTextureMatches=").append(draw.textureMatches()).append('\n')
                        .append("worldSubmittedTexture=").append(draw.submittedTexture()).append('\n')
                        .append("worldForearmWidth=").append(draw.forearmWidth()).append('\n')
                        .append("worldDrawDying=").append(draw.dying()).append('\n')
                        .append("worldDrawAction=").append(draw.action()).append('\n')
                        .append("worldDrawFirstAction=").append(draw.firstAction()).append('\n');
            }
            appendExperience(state, selfCapability, publisher, publisherCapability);
        }
        if (stress) appendStress(state, client);
        String nextState = state.toString();
        if (!nextState.equals(lastState)) {
            lastState = nextState;
            Signals.write("state-" + role, nextState);
        }
    }

    private void appendExperience(StringBuilder state, PlayerCapability self, LookProtocol.Appearance own,
                                  PlayerCapability publisher) {
        String phase = ShowcaseClient.status();
        if (role.equals("Publisher") && connections > 1 && self != null && ClientModelManager.hasLocalShowcaseSource(MODEL)
                && (own == null || own.kind() != LookProtocol.Kind.CUSTOM)
                && List.of("packing", "uploading", "validating").contains(phase)) {
            if (pendingRestoreTicks++ == 0) firstPendingModel = ClientModelCatalog.displayPath(self.getModelId());
            if (MODEL.equals(self.getModelId()) && self.isModelReady()) {
                pendingSourceTicks++;
                pendingSourceTexture = self.getCurrentTextureName();
                pendingSourcePhase = phase;
            }
        }
        var screen = Minecraft.getInstance().gui.screen();
        state.append("packCalls=").append(WireTap.PACK_CALLS.get()).append('\n')
                .append("pendingRestoreTicks=").append(pendingRestoreTicks).append('\n')
                .append("pendingSourceTicks=").append(pendingSourceTicks).append('\n')
                .append("pendingSourceTexture=").append(pendingSourceTexture).append('\n')
                .append("pendingSourcePhase=").append(pendingSourcePhase).append('\n')
                .append("firstPendingModel=").append(firstPendingModel).append('\n')
                .append("ownModel=").append(self == null ? "" : ClientModelCatalog.displayPath(self.getModelId())).append('\n')
                .append("ownModelLocal=").append(self != null && ClientModelCatalog.isLocalKey(self.getModelId())).append('\n')
                .append("ownTransient=").append(self != null && self.hasTransientModel()).append('\n')
                .append("ownModelReady=").append(self != null && self.isModelReady()).append('\n')
                .append("ownTexture=").append(self != null && self.isModelReady() ? self.getCurrentTextureName() : "").append('\n')
                .append("bundledBoyReady=").append(ClientModelManager.peekLoadedModel(
                        ClientModelCatalog.builtinKey("misc/3_default_boy")) != null).append('\n')
                .append("liveCatalogFixture=").append(ClientModelManager.isServerDirectoryModel("server-reload-fixture")).append('\n')
                .append("directoryFixtureReady=").append(ClientModelManager.isServerDirectoryModel("directory-fixture")
                        && !ClientModelManager.isDirectoryModelDeferred("directory-fixture")).append('\n')
                .append("ownCardReady=").append(screen instanceof PlayerModelScreen
                        && ClientModelManager.hasLocalShowcaseSource(MODEL) && !ClientModelManager.isModelPending(MODEL)).append('\n')
                .append("replacementCardReady=").append(screen instanceof PlayerModelScreen
                        && ClientModelManager.getModelContext(ClientModelCatalog.localKey("replacement-fixture")).isPresent()).append('\n')
                .append("privateCardReady=").append(screen instanceof PlayerModelScreen
                        && ClientModelManager.hasLocalShowcaseSource(ClientModelCatalog.localKey("private-fixture"))
                        && !ClientModelManager.isModelPending(ClientModelCatalog.localKey("private-fixture"))).append('\n')
                .append("playerInstances=").append(playerInstances).append('\n')
                .append("publisherDrawnTexture=").append(publisher != null && publisher.hasTransientModel()
                        && publisher.isModelReady() ? publisher.getCurrentTextureName() : "").append('\n')
                .append("deathScreen=").append(screen instanceof DeathScreen).append('\n')
                .append("canRespawn=").append(canRespawn(screen)).append('\n');
    }

    private static String selectedHoldClip(PlayerCapability capability) {
        if (capability == null || !capability.isModelReady()) return "";
        for (var controller : capability.getAnimationData().getAnimationControllers()) {
            if (controller.getName().equals("player.hold_mainhand")) {
                var clip = controller.selectedClip();
                return clip == null ? "(ambiguous)" : clip.animationName;
            }
        }
        return "";
    }

    private static float outfitScale(PlayerCapability capability) {
        return boneScale(capability, "fixture_outfit");
    }

    private static boolean canRespawn(Screen screen) {
        return screen instanceof DeathScreen && modelWidget(screen, "deathScreen.respawn")
                .map(widget -> widget.visible && widget.active).orElse(false);
    }

    private static void appendInspection(StringBuilder state, Screen screen) {
        var inspection = ShowcaseClient.inspection();
        var look = inspection == null ? null : inspection.look();
        var preview = screen instanceof ShowcaseAdminScreen && look != null ? WireTap.preview : null;
        state.append("inspectionActive=").append(inspection != null).append('\n')
                .append("inspectionOwner=").append(look == null ? "" : look.player()).append('\n')
                .append("inspectionPulls=").append(WireTap.INSPECTION_PULLS.get()).append('\n')
                .append("inspectionStops=").append(WireTap.INSPECTION_STOPS.get()).append('\n')
                .append("inspectionStatus=").append(ShowcaseClient.inspectionStatus()).append('\n')
                .append("previewAvatar=").append(preview == null ? "" : preview.dummy()).append('\n')
                .append("previewModel=").append(preview != null && preview.model()).append('\n')
                .append("previewTexture=").append(preview == null ? "" : preview.texture()).append('\n')
                .append("previewYaw=").append(preview == null ? 0 : preview.yaw()).append('\n');
        appendAppearance(state, "inspection", look);
    }

    private static void appendStress(StringBuilder state, Minecraft client) {
        state.append("sharedSource=").append(ClientModelManager.hasLocalShowcaseSource(SHARED_MODEL)).append('\n');
        appendAppearance(state, "self", ShowcaseClient.appearance(client.player.getUUID()));
        for (int i = 0; i < STRESS_IDS.size(); i++) {
            UUID id = STRESS_IDS.get(i);
            var appearance = ShowcaseClient.appearance(id);
            var player = client.level.getPlayerByUUID(id);
            var cap = player == null ? null : PlayerCapability.get(player).orElse(null);
            boolean bound = appearance != null && cap != null && cap.hasTransientModel() && cap.isModelReady()
                    && cap.getModelId().equals("showcase:" + appearance.sha256());
            state.append("loaded-").append(STRESS_PUBLISHERS.get(i)).append('=')
                    .append(bound ? appearance.sha256() : "").append('\n');
        }
    }

    private static void appendAttachments(StringBuilder state, Minecraft client, ModelAssembly remote) {
        String ids = Signals.read("attachments");
        if (ids.isEmpty()) return;
        String[] parts = ids.split(" ");
        var cart = client.level.getEntity(Integer.parseInt(parts[0]));
        var arrow = client.level.getEntity(Integer.parseInt(parts[1]));
        var vehicle = cart == null ? null : VehicleCapability.get(cart).orElse(null);
        var projectile = arrow == null ? null : ProjectileCapability.get(arrow).orElse(null);
        String arrowState = attachmentState(projectile, remote);
        if (arrowState.equals("other") && projectile.resolveAttachmentOwner() == client.player
                && ShowcaseClient.mode() == LookProtocol.Mode.LOCAL && projectile.isModelReady()) {
            var own = PlayerCapability.get(client.player).orElse(null);
            if (own != null && own.isModelReady() && projectile.getRenderShape().context == own.getModelAssembly()) {
                arrowState = "local";
            }
        }
        state.append("cartState=").append(attachmentState(vehicle, remote)).append('\n')
                .append("arrowState=").append(arrowState).append('\n')
                .append("cartPrivateScale=").append(boneScale(vehicle, "fixture_attachment_private")).append('\n')
                .append("cartSnapshotScale=").append(boneScale(vehicle, "fixture_attachment_snapshot")).append('\n')
                .append("arrowPrivateScale=").append(boneScale(projectile, "fixture_attachment_private")).append('\n')
                .append("arrowSnapshotScale=").append(boneScale(projectile, "fixture_attachment_snapshot")).append('\n')
                .append("arrowOwnerLocalScale=").append(boneScale(projectile, "fixture_attachment_owner_local")).append('\n')
                .append("arrowLatchedScale=").append(boneScale(projectile, "fixture_attachment_latched")).append('\n');
    }

    private static String attachmentState(GeoEntity<?> entity, ModelAssembly remote) {
        if (entity == null) return "missing";
        if (!entity.hasTransientModel()) return "vanilla";
        return remote != null && entity.isModelReady() && entity.getRenderShape().context == remote
                ? "remote" : "other";
    }

    private static boolean hasModelMenuButton(PlayerModelScreen screen, String key) {
        return modelWidget(screen, key).isPresent();
    }

    private static java.util.Optional<AbstractWidget> modelWidget(Screen screen, String key) {
        return screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                .filter(widget -> hasLabel(widget.getMessage().getContents(), key)
                        || widget instanceof ModelMenuTooltipAccessor accessor && accessor.showcase$getTooltip() != null
                        && accessor.showcase$getTooltip().stream().anyMatch(line -> hasLabel(line.getContents(), key)))
                .findFirst();
    }

    private static boolean hasLabel(net.minecraft.network.chat.ComponentContents contents, String key) {
        return contents instanceof TranslatableContents text && key.equals(text.getKey());
    }

    private static void click(Screen screen, String key) {
        click(screen, modelWidget(screen, key).orElseThrow(() -> new IllegalStateException("Missing widget " + key)));
    }

    private static void click(Screen screen, AbstractWidget widget) {
        if (!widget.visible || !widget.active || widget.getX() < 0 || widget.getY() < 0
                || widget.getX() + widget.getWidth() > screen.width || widget.getY() + widget.getHeight() > screen.height) {
            throw new IllegalStateException("Widget unavailable in the viewport: " + widget.getMessage().getString());
        }
        clickAt(screen, widget.getX() + widget.getWidth() / 2.0, widget.getY() + widget.getHeight() / 2.0);
    }

    private static void clickAt(Screen screen, double x, double y) {
        var event = new MouseButtonEvent(x, y, new MouseButtonInfo(0, 0));
        if (!screen.mouseClicked(event, false)) throw new IllegalStateException("Screen did not consume widget click");
        screen.mouseReleased(event);
    }

    private static boolean isLimitsScreen(Screen screen) {
        return screen != null && hasLabel(screen.getTitle().getContents(), LIMITS_TITLE);
    }

    private static List<EditBox> limitsFields(Screen screen) {
        if (!isLimitsScreen(screen)) throw new IllegalStateException("Expected the transfer settings screen");
        var fields = screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                .filter(field -> !hasLabel(field.getMessage().getContents(), LIMITS_EXPIRY)
                        && !hasLabel(field.getMessage().getContents(), LIMITS_MAID_EXPIRY)).toList();
        if (fields.size() != LIMITS_FIELDS.size()) throw new IllegalStateException("Expected five transfer settings fields");
        for (int i = 0; i < fields.size(); i++) {
            if (!hasLabel(fields.get(i).getMessage().getContents(), LOOK_MENU + "limits." + LIMITS_FIELDS.get(i))) {
                throw new IllegalStateException("Unexpected transfer settings field at index " + i);
            }
        }
        return fields;
    }

    private static EditBox limitsExpiry(Screen screen, String label) {
        var matches = screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                .filter(field -> hasLabel(field.getMessage().getContents(), label)).toList();
        if (matches.size() != 1) throw new IllegalStateException("Expected one expiry field for " + label);
        return matches.getFirst();
    }

    private static CycleButton<?> limitsToggle(Screen screen) {
        return limitsCycle(screen, LOOK_MENU + "limits.uploads");
    }

    private static CycleButton<?> limitsMode(Screen screen) {
        var modes = screen.children().stream().filter(widget -> widget instanceof CycleButton<?> cycle
                && cycle.getValue() instanceof LookProtocol.Mode).toList();
        if (modes.size() != 3) {
            throw new IllegalStateException("Expected separate player, maid and bot settings mode cycles");
        }
        limitsCycle(screen, LOOK_MENU + "limits.default_maid_mode");
        return modes.stream().map(widget -> (CycleButton<?>) widget)
                .filter(cycle -> hasCycleLabel(cycle.getMessage().getContents(), LIMITS_DEFAULT_MODE))
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing player default appearance mode"));
    }

    private static CycleButton<?> limitsCycle(Screen screen, String key) {
        var matches = screen.children().stream().filter(widget -> widget instanceof CycleButton<?> cycle
                && hasCycleLabel(cycle.getMessage().getContents(), key)).toList();
        if (matches.size() != 1) throw new IllegalStateException("Expected one settings cycle for " + key);
        return (CycleButton<?>) matches.getFirst();
    }

    private static boolean hasCycleLabel(net.minecraft.network.chat.ComponentContents contents, String key) {
        if (!(contents instanceof TranslatableContents text)) return false;
        if (key.equals(text.getKey())) return true;
        for (Object argument : text.getArgs()) {
            if (argument instanceof net.minecraft.network.chat.Component label
                    && hasCycleLabel(label.getContents(), key)) return true;
        }
        return false;
    }

    private static void editDefaultMode(Screen screen, String key, LookProtocol.Mode requested) {
        var cycle = limitsCycle(screen, key);
        for (int i = 0; i < LookProtocol.Mode.values().length; i++) {
            if (cycle.getValue() == requested) return;
            click(screen, cycle);
        }
        throw new IllegalStateException("Could not choose default appearance mode " + requested);
    }

    private static void editLimits(Screen screen, String[] input) {
        var fields = limitsFields(screen);
        boolean uploads = Boolean.parseBoolean(input[1]);
        var toggle = limitsToggle(screen);
        if (!toggle.getValue().equals(uploads)) click(screen, toggle);
        for (int i = 0; i < fields.size(); i++) editField(screen, fields.get(i), input[i + 2]);
    }

    private static void editField(Screen screen, EditBox field, String value) {
        if (field.getValue().equals(value)) return;
        click(screen, field);
        screen.keyPressed(new KeyEvent(org.lwjgl.glfw.GLFW.GLFW_KEY_A, 0, org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL));
        for (int point : value.codePoints().toArray()) screen.charTyped(new CharacterEvent(point));
        if (!value.equals(field.getValue())) throw new IllegalStateException("Could not edit " + field.getMessage().getString());
    }

    static void chooseTexture(ModernPlayerTextureScreen screen, String name) {
        try {
            var rows = OptionScreen.class.getDeclaredField("activeRows");
            rows.setAccessible(true);
            var grid = ((List<?>) rows.get(screen)).stream().filter(TextureGrid.class::isInstance)
                    .map(TextureGrid.class::cast).findFirst().orElseThrow();
            int index = screen.textureMap.getKeys().indexOf(name);
            int slotWidth = 54 + 4;
            int columns = Math.max(1, (grid.getWidth() + 4) / slotWidth);
            if (index < 0 || index >= columns) throw new IllegalStateException("Expected a visible first-row texture " + name);
            clickAt(screen, grid.getX() + index * slotWidth + 27.0, grid.getY() + 35.0);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not locate the actual texture grid", e);
        }
    }

    private static void appendAppearance(StringBuilder b, String prefix, LookProtocol.Appearance appearance) {
        b.append(prefix).append("Kind=").append(appearance == null ? "NONE" : appearance.kind()).append('\n');
        if (appearance == null) return;
        b.append(prefix).append("Mode=").append(appearance.mode()).append('\n')
                .append(prefix).append("Action=").append(appearance.action()).append('\n')
                .append(prefix).append("ActionStart=").append(appearance.actionStart()).append('\n')
                .append(prefix).append("ActionEnd=").append(appearance.actionEnd()).append('\n')
                .append(prefix).append("ActionHold=").append(appearance.actionHold()).append('\n')
                .append(prefix).append("ActionResumed=").append(appearance.actionResumed()).append('\n')
                .append(prefix).append("Revision=").append(appearance.revision()).append('\n')
                .append(prefix).append("Bytes=").append(appearance.packedBytes()).append('\n')
                .append(prefix).append("Model=").append(appearance.model()).append('\n')
                .append(prefix).append("Texture=").append(appearance.texture()).append('\n')
                .append(prefix).append("Sha=").append(appearance.sha256()).append('\n');
    }

    private void apply(String[] input) {
        switch (input[0]) {
            case "local" -> ShowcaseClient.setMode(LookProtocol.Mode.LOCAL);
            case "public" -> ShowcaseClient.setMode(LookProtocol.Mode.PUBLIC);
            case "vanilla" -> ShowcaseClient.setMode(LookProtocol.Mode.VANILLA);
            case "play" -> ShowcaseModels.playSelectedAction(input[1]);
            case "play-stop" -> ShowcaseModels.playSelectedAction("");
            case "death-action" -> {
                if (!Minecraft.getInstance().player.isDeadOrDying() || !ShowcaseClient.sendAction(input[1], 0)) {
                    throw new IllegalStateException("Expected an action request from the dying publisher");
                }
            }
            case "motion-camera" -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
            case "motion-chat-key" -> {
                var client = Minecraft.getInstance();
                var lock = AnimationRouletteKey.KEY_LOCK;
                var original = InputConstants.getKey(lock.saveString());
                int keyCode = org.lwjgl.glfw.GLFW.GLFW_KEY_L;
                client.gui.setScreen(new net.minecraft.client.gui.screens.ChatScreen("", true));
                try {
                    lock.setKey(InputConstants.Type.KEYSYM.getOrCreate(keyCode));
                    var key = net.minecraft.client.KeyboardHandler.class.getDeclaredMethod("keyPress", long.class,
                            int.class, net.minecraft.client.input.KeyEvent.class);
                    key.setAccessible(true);
                    key.invoke(client.keyboardHandler, client.getWindow().handle(), 1,
                            new KeyEvent(keyCode, 0, 0));
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException("Could not dispatch the lock key through chat", failure);
                } finally {
                    lock.setKey(original);
                    client.gui.setScreen(null);
                }
            }
            case "motion-toggle-lock" -> org.openysm.showcase.client.event.AnimationLockEvent.toggleLock();
            case "check-arm-visibility" -> {
                var mc = Minecraft.getInstance();
                var cap = PlayerCapability.get(mc.player).orElseThrow();
                var hands = org.openysm.showcase.client.renderer.RendererManager.getHandRenderer();
                var pose = hands.prepareHandPose(mc.player, cap, mc.getDeltaTracker().getGameTimeDeltaPartialTick(false));
                if (pose == null) throw new IllegalStateException("Missing first-person pose");
                var bones = pose.model().getGeoModel().bakedBones();
                int checked = 0;
                for (int i = 0; i < bones.size(); i++) {
                    var name = bones.get(i).name;
                    if (name.endsWith("Arm")) continue;
                    float live = name.endsWith("independentFP") ? 1.25f : 1f;
                    float expected = name.endsWith("sleeveFP") ? Float.parseFloat(input[1]) : live;
                    int scale = 12 * i + 6;
                    if (pose.arms()[scale] != expected || pose.model().getMatrixData()[scale] != live) {
                        throw new IllegalStateException("Arm visibility " + name + ": " + pose.arms()[scale]
                                + " live=" + pose.model().getMatrixData()[scale] + " expected=" + expected);
                    }
                    checked++;
                }
                if (checked != 8) throw new IllegalStateException("Missing arm visibility controls: " + checked);
            }
            case "check-item-stages" -> {
                var cap = PlayerCapability.get(Minecraft.getInstance().player).orElseThrow();
                var parts = cap.getModelAssembly().getAnimationBundle().firstPersonParts();
                var slots = List.of("hold_mainhand", "use_mainhand", "swing", "hold_offhand", "use_offhand", "swing_offhand");
                for (var slot : slots) {
                    var expected = slot + "$minecraft:apple";
                    if (!parts.hasBinding(expected) || !parts.hasBinding(slot + ":different")
                            || parts.matchesAction(expected, slot + ":different", null, false)
                            || parts.matchesAction(expected, null, null, false)
                            || parts.matchesAction("", slot + ":continued", null, false)) {
                        throw new IllegalStateException("Invalid item-stage binding: " + slot);
                    }
                    for (var other : slots) {
                        if (parts.matchesAction(expected, other + ":continued", null, false) != slot.equals(other)) {
                            throw new IllegalStateException("Incorrect continuation: " + slot + " -> " + other);
                        }
                    }
                }
            }
            case "check-author-avatars" -> {
                var assembly = PlayerCapability.get(Minecraft.getInstance().player).orElseThrow().getModelAssembly();
                var registry = assembly.getTextureRegistry();
                if (assembly.getModelData().getExtraInfo().getAuthors().size() != 3 || registry.getAuthorAvatar(0) != null) {
                    throw new IllegalStateException("Unexpected LOCAL author rows");
                }
                try (var first = registry.getAuthorAvatar(1).decode(); var second = registry.getAuthorAvatar(2).decode()) {
                    if (first.getWidth() != 32 || second.getWidth() != 256) {
                        throw new IllegalStateException("Incorrect LOCAL avatar widths: " + first.getWidth() + ", " + second.getWidth());
                    }
                }
            }
            case "motion-roaming" -> {
                var cap = PlayerCapability.get(Minecraft.getInstance().player).orElseThrow();
                cap.awaitAsyncResult();
                cap.getServerVarContainer().putProperty(org.openysm.showcase.geckolib3.core.molang.util.StringPool.computeIfAbsent("fixture_motion"),
                        Float.parseFloat(input[1]));
            }
            case "refresh-models" -> click(Minecraft.getInstance().gui.screen(), "gui.openysm_showcase.refresh_models");
            case "motion-play" -> {
                var player = Minecraft.getInstance().player;
                var cap = PlayerCapability.get(player).orElseThrow();
                var menu = cap.getModelAssembly().getModelData().getModelProperties().getExtraAnimation();
                String id = menu.getKeyAt(Integer.parseInt(input[1]));
                if (cap.getAnimation(id) == null) throw new IllegalStateException("Fixture action missing from loaded model");
                importedAction = id;
                ShowcaseModels.playSelectedAction(id);
            }
            case "motion-stop-burst" -> {
                var look = java.util.Objects.requireNonNull(ShowcaseClient.appearance(PUBLISHER));
                for (int i = 0; i < 64; i++) {
                    send(new LookProtocol.Cosmetics(look.intent(), look.revision(), look.texture(), false, "", 0,
                            java.util.Map.of("v.roaming.fixture_motion", (float) i)));
                }
                ShowcaseModels.playSelectedAction("");
            }
            case "walk" -> {
                forwardConsumed = false;
                forwardTicks = input.length > 1 ? Integer.parseInt(input[1]) : 3;
            }
            case "select" -> ShowcaseClient.select(MODEL, input.length > 1 && "animated".equals(input[1]) ? "§aSurface" : TEXTURE);
            case "select-shared" -> ShowcaseClient.select(SHARED_MODEL, TEXTURE);
            case "select-imported" -> {
                var imported = ClientModelManager.getModelContext(IMPORTED_MODEL).orElseThrow();
                var textures = imported.getAnimationBundle().getTextures();
                ShowcaseClient.select(IMPORTED_MODEL, textures.getKeyAt(0));
            }
            case "sync-model-event" -> {
                var client = Minecraft.getInstance();
                var capability = PlayerCapability.get(client.player).orElseThrow();
                var function = capability.resolveExpression("fixture_send");
                if (function == null) throw new IllegalStateException("Missing model event trigger function");
                client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                capability.getEvaluationContext().execute(function, true, false, null);
            }
            case "rebuild-local-controllers" -> {
                var cap = PlayerCapability.get(Minecraft.getInstance().player).orElseThrow();
                cap.awaitAsyncResult();
                long generation = cap.showcaseGeneration();
                cap.clearAnimationControllers();
                if (generation == cap.showcaseGeneration()) throw new IllegalStateException("Controllers did not reset");
            }
            case "authored-radio" -> {
                var capability = PlayerCapability.get(Minecraft.getInstance().player).orElseThrow();
                var button = capability.getModelAssembly().getModelData().getModelProperties()
                        .getExtraAnimationButtons().get("fixture_palette");
                var forms = button.getConfigForms();
                int index = forms[0] instanceof org.openysm.showcase.resource.models.forms.RadioConfig ? 0 : 1;
                var form = (org.openysm.showcase.resource.models.forms.RadioConfig) forms[index];
                int option = input.length > 1 && input[1].equals("ochre") ? 0 : 1;
                org.openysm.showcase.internal.gui.molang.MolangOption.executeForm(capability, button.getId(), index,
                        form, option, form.getLabels().getValueAt(option));
            }
            case "verify-directory-roaming" -> {
                var client = Minecraft.getInstance();
                var publisher = client.level.getPlayerInAnyDimension(PUBLISHER);
                var capability = PlayerCapability.get(publisher).orElseThrow();
                if (!capability.isModelReady() || capability.hasTransientModel() || capability.isLocalPlayerModel()) {
                    throw new IllegalStateException("Expected the observer's directory model");
                }
                capability.awaitAsyncResult();
                int name = org.openysm.showcase.geckolib3.core.molang.util.StringPool.computeIfAbsent("fixture_directory_roaming");
                var values = new it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap();
                values.put(name, 17f);
                capability.updateMolangVars(capability.getModelAssembly().getModelData().getHashId(), values);
                capability.setShowcaseValues(java.util.Map.of());
                var holder = capability.getServerVarContainer();
                if (holder == null || !Float.valueOf(17f).equals(holder.getProperty(name))) {
                    throw new IllegalStateException("An empty Showcase snapshot shadowed the directory roaming holder");
                }
            }
            case "authored-outfit" -> {
                var capability = PlayerCapability.get(Minecraft.getInstance().player).orElseThrow();
                var button = capability.getModelAssembly().getModelData().getModelProperties()
                        .getExtraAnimationButtons().get("fixture_palette");
                var form = (org.openysm.showcase.resource.models.forms.CheckboxConfig) button.getConfigForms()[0];
                int option = Integer.parseInt(input[1]);
                org.openysm.showcase.internal.gui.molang.MolangOption.executeForm(capability, button.getId(), 0,
                        form, option, form.getValue() + "=" + option);
            }
            case "model-menu" -> Minecraft.getInstance().gui.setScreen(new PlayerModelScreen());
            case "admin-open" -> {
                var client = Minecraft.getInstance();
                adminHome = (PlayerModelScreen) client.gui.screen();
                adminHome.resize(240, 160);
                click(adminHome, ADMIN_BUTTON);
                if (!(client.gui.screen() instanceof ShowcaseAdminScreen)) {
                    throw new IllegalStateException("YSM home did not open server management directly");
                }
            }
            case "admin-refresh" -> click(Minecraft.getInstance().gui.screen(), LOOK_MENU + "admin.refresh");
            case "admin-revoke" -> click(Minecraft.getInstance().gui.screen(), LOOK_MENU + "admin.revoke_short");
            case "admin-cap" -> {
                var client = Minecraft.getInstance();
                var screen = client.gui.screen();
                screen.resize(240, 160);
                click(screen, LIMITS_TITLE);
                screen = client.gui.screen();
                if (!isLimitsScreen(screen)) throw new IllegalStateException("Manager did not open transfer settings");
                screen.resize(240, 160);
            }
            case "limits-edit" -> editLimits(Minecraft.getInstance().gui.screen(), input);
            case "limits-expiry", "limits-maid-expiry" -> {
                var screen = Minecraft.getInstance().gui.screen();
                editField(screen, limitsExpiry(screen, input[0].equals("limits-expiry") ? LIMITS_EXPIRY : LIMITS_MAID_EXPIRY), input[1]);
            }
            case "limits-mode", "limits-bot-mode" -> editDefaultMode(Minecraft.getInstance().gui.screen(),
                    input[0].equals("limits-mode") ? LIMITS_DEFAULT_MODE : LIMITS_BOT_MODE, LookProtocol.Mode.valueOf(input[1]));
            case "seed-local-choice" -> {
                if (!ClientModelManager.hasLocalShowcaseSource(MODEL)) throw new IllegalStateException("Local fixture model is missing");
                ClientOnlySelection.save(MODEL, TEXTURE);
            }
            case "limits-persist" -> {
                var screen = Minecraft.getInstance().gui.screen();
                var toggle = limitsCycle(screen, LOOK_MENU + "limits.persist_actions");
                click(screen, toggle);
                if (!Boolean.TRUE.equals(toggle.getValue())) throw new IllegalStateException("Persistence toggle did not turn on");
            }
            case "limits-save" -> click(Minecraft.getInstance().gui.screen(), LIMITS_SAVE);
            case "limits-try-invalid" -> {
                var screen = Minecraft.getInstance().gui.screen();
                var save = modelWidget(screen, LIMITS_SAVE).orElseThrow();
                if (save.active || !save.visible) throw new IllegalStateException("Invalid limits did not disable Save");
                var event = new MouseButtonEvent(save.getX() + save.getWidth() / 2.0,
                        save.getY() + save.getHeight() / 2.0, new MouseButtonInfo(0, 0));
                screen.mouseClicked(event, false);
                screen.mouseReleased(event);
            }
            case "limits-back" -> click(Minecraft.getInstance().gui.screen(), "gui.back");
            case "admin-close" -> ((ShowcaseAdminScreen) Minecraft.getInstance().gui.screen()).onClose();
            case "inspection-memory-budget" -> {
                // Forge Config API Port is nested in the actual runtime and not on the fixture's javac path.
                try {
                    var field = org.openysm.showcase.config.GeneralConfig.class.getField("SHOWCASE_MODEL_MEMORY_MB");
                    Object value = field.get(null);
                    value.getClass().getMethod("set", Object.class).invoke(value, Integer.valueOf(input[1]));
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException("Could not set the isolated inspection memory budget", failure);
                }
            }
            case "inspect-row", "inspect-cancel-on-pull" -> {
                var screen = (ShowcaseAdminScreen) Minecraft.getInstance().gui.screen();
                WireTap.preview = null;
                if (input[0].equals("inspect-cancel-on-pull")) stopAfterInspectionPull = WireTap.INSPECTION_PULLS.get();
                var row = screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                        .filter(widget -> widget.getMessage().getString().startsWith(input[1])).findFirst().orElseThrow();
                click(screen, row);
            }
            case "inspect-rotate" -> {
                var screen = (ShowcaseAdminScreen) Minecraft.getInstance().gui.screen();
                var widget = modelWidget(screen, LOOK_MENU + "admin.preview_title").orElseThrow();
                double x = widget.getX() + widget.getWidth() / 2.0;
                double y = widget.getY() + widget.getHeight() / 2.0;
                var buttons = new MouseButtonInfo(0, 0);
                if (!screen.mouseClicked(new MouseButtonEvent(x, y, buttons), false)) {
                    throw new IllegalStateException("Inspection preview did not accept the drag start");
                }
                var moved = new MouseButtonEvent(x + 20, y, buttons);
                if (!screen.mouseDragged(moved, 20, 0)) throw new IllegalStateException("Inspection preview did not rotate");
                screen.mouseReleased(moved);
            }
            case "inspect-screenshot" -> {
                var renderer = Minecraft.getInstance().gameRenderer;
                Screenshot.takeScreenshot(renderer.mainRenderTarget(), image -> {
                    try (image) {
                        image.writeToFile(Signals.path("inspection-" + input[1] + ".png"));
                        Signals.write("screenshot-" + role, input[1]);
                    } catch (java.io.IOException failure) {
                        throw new java.io.UncheckedIOException(failure);
                    }
                });
            }
            case "look-menu" -> {
                var client = Minecraft.getInstance();
                client.gui.setScreen(new PlayerModelScreen());
                click(client.gui.screen(), LOOK_MENU + "title");
                if (!(client.gui.screen() instanceof ShowcaseModeScreen)) {
                    throw new IllegalStateException("YSM home did not open the appearance modes");
                }
            }
            case "look-mode" -> click((ShowcaseModeScreen) Minecraft.getInstance().gui.screen(), LOOK_MENU + "mode." + input[1]);
            case "look-confirm" -> click((ConfirmScreen) Minecraft.getInstance().gui.screen(), LOOK_MENU + "mode.public");
            case "look-cancel" -> click((ConfirmScreen) Minecraft.getInstance().gui.screen(), "gui.cancel");
            case "menu-close" -> Minecraft.getInstance().gui.setScreen(null);
            case "misc-folder" -> {
                Screen screen = Minecraft.getInstance().gui.screen();
                var folder = screen.children().stream().filter(PackIconButton.class::isInstance).map(PackIconButton.class::cast)
                        .filter(button -> button.packPath().equals("misc/")).findFirst().orElse(null);
                if (folder != null) click(screen, folder);
                var ids = screen.children().stream().filter(ModelButton.class::isInstance).map(ModelButton.class::cast)
                        .map(ModelButton::targetModelId).toList();
                var expected = org.openysm.showcase.model.BundledModels.PATHS.stream().map(ClientModelCatalog::builtinKey).toList();
                if (ids.size() != expected.size() || !ids.containsAll(expected)) {
                    throw new IllegalStateException("Duplicate or missing bundled model tiles: " + ids);
                }
            }
            case "bundled-skin" -> {
                // Give the real player entity a synthetic skin-provider result using the bundled 64x64 textures.
                if (input[1].equals("default")) WireTap.fixtureSkin = null;
                else {
                    boolean slim = input[1].equals("slim");
                    var texture = net.minecraft.resources.Identifier.fromNamespaceAndPath("openysm_showcase",
                            slim ? "builtin/misc/1_alex/textures/gsl.png" : "builtin/misc/2_steve/textures/tartaric_acid.png");
                    var body = new net.minecraft.core.ClientAsset.ResourceTexture(
                            net.minecraft.resources.Identifier.fromNamespaceAndPath("openysm_showcase", "fixture/player_skin"), texture);
                    WireTap.fixtureSkin = net.minecraft.world.entity.player.PlayerSkin.insecure(body, null, null,
                            slim ? net.minecraft.world.entity.player.PlayerModelType.SLIM : net.minecraft.world.entity.player.PlayerModelType.WIDE);
                }
            }
            case "misc-pick" -> {
                Screen screen = Minecraft.getInstance().gui.screen();
                String path = input.length == 1 ? "3_default_boy" : input[1];
                var id = ClientModelCatalog.builtinKey("misc/" + path);
                var button = screen.children().stream().filter(ModelButton.class::isInstance).map(ModelButton.class::cast)
                        .filter(model -> model.targetModelId().equals(id)).findFirst().orElseThrow();
                click(screen, button);
            }
            case "experience-pick" -> {
                var screen = (PlayerModelScreen) Minecraft.getInstance().gui.screen();
                String key = switch (input[1]) {
                    case "local" -> MODEL;
                    case "replacement" -> ClientModelCatalog.localKey("replacement-fixture");
                    case "private" -> ClientModelCatalog.localKey("private-fixture");
                    case "directory" -> "directory-fixture";
                    case "builtin-default" -> "default";
                    default -> throw new IllegalArgumentException(input[1]);
                };
                var card = screen.children().stream().filter(ModelButton.class::isInstance).map(ModelButton.class::cast)
                        .filter(button -> button.targetModelId().equals(key)).findFirst().orElseThrow();
                click(screen, card);
            }
            case "experience-textures" -> click(Minecraft.getInstance().gui.screen(), "gui.openysm_showcase.model.texture");
            case "experience-texture" -> chooseTexture((ModernPlayerTextureScreen) Minecraft.getInstance().gui.screen(), input[1]);
            case "experience-action-texture" -> ShowcaseClient.texture(MODEL, input[1]);
            case "builtin-invalid-texture" -> ShowcaseClient.select("default", "fixture-not-an-authored-texture");
            case "upload-barrier" -> WireTap.armUploadBarrier(input[1]);
            case "upload-release" -> WireTap.releaseUploadOffer();
            case "cutover-arm" -> {
                var ids = Signals.read("attachments").split(" ");
                var assembly = ShowcaseClient.remoteAssembly(PUBLISHER);
                var accent = (org.openysm.showcase.client.texture.OuterFileTexture) assembly.getAnimationBundle().getTextures().get("accent");
                try (var image = accent.decode()) {
                    int pixel = image.getPixel(0, 0);
                    if (pixel != 0xff808080) throw new AssertionError("Remote gray PNG: " + Integer.toHexString(pixel));
                }
                WireTap.armAttachments(Integer.parseInt(ids[0]), Integer.parseInt(ids[1]), ShowcaseClient.appearance(PUBLISHER).revision(),
                        assembly);
                WireTap.armCutover(PUBLISHER, input[1]);
            }
            case "cutover-release" -> WireTap.releaseCutover(input[1]);
            case "expect-world-look" -> WireTap.expectWorldLook("showcase:" + input[1], input[2]);
            case "experience-respawn" -> click(Minecraft.getInstance().gui.screen(), "deathScreen.respawn");
            case "experience-rejoin" -> {
                var client = Minecraft.getInstance();
                reconnectTarget = java.util.Objects.requireNonNull(client.getCurrentServer());
                client.disconnect(new TitleScreen(), false);
            }
            case "settings-disclaimer" -> HudFixture.acknowledgeDisclaimer(Minecraft.getInstance());
            case "settings-edit" -> HudFixture.editSettings(Minecraft.getInstance(), input[1]);
            case "settings-read" -> HudFixture.checkSettings(Minecraft.getInstance());
            case "settings-select" -> ShowcaseClient.select(SETTINGS_MODEL, "");
            case "settings-texture" -> {
                ShowcaseClient.texture(SETTINGS_MODEL, input[1]);
                if (input.length > 2 && input[2].equals("public")) ShowcaseClient.sendAction("", 0);
            }
            case "settings-rejoin" -> {
                var server = Minecraft.getInstance().getCurrentServer();
                if (server == null) throw new IllegalStateException("Missing fixture server address on rejoin");
                reconnectTarget = input.length > 2 ? new ServerData(server.name, input[2], server.type()) : server;
            }
            case "hud-edit" -> HudFixture.edit(Minecraft.getInstance(), input[1].equals("save"));
            case "hud-read" -> Signals.write("hud-" + role, ExtraPlayerRenderConfig.read().toString());
            case "pick-settings", "pick-local", "pick-directory" -> {
                var screen = (PlayerModelScreen) Minecraft.getInstance().gui.screen();
                String key = switch (input[0]) {
                    case "pick-settings" -> SETTINGS_MODEL;
                    case "pick-local" -> MODEL;
                    default -> MODEL_PATH;
                };
                for (var widget : screen.children()) {
                    if (widget instanceof ModelButton button && key.equals(button.targetModelId())) {
                        button.onPress(new MouseButtonEvent(button.getX() + 1, button.getY() + 1, new MouseButtonInfo(0, 0)));
                        break;
                    }
                }
            }
            case "legacy-local-favorite" -> StarModelsCapability.get(Minecraft.getInstance().player).orElseThrow()
                    .addModel("local/" + MODEL_PATH);
            case "toggle-favorite" -> {
                var screen = (PlayerModelScreen) Minecraft.getInstance().gui.screen();
                screen.children().stream().filter(ModIconButton.class::isInstance).map(ModIconButton.class::cast)
                        .findFirst().ifPresent(button -> button.onPress(new MouseButtonEvent(button.getX() + 1,
                                button.getY() + 1, new MouseButtonInfo(0, 0))));
            }
            case "rapid-local" -> {
                ShowcaseClient.select(MODEL, TEXTURE);
                ShowcaseClient.select(MODEL, TEXTURE);
                ShowcaseClient.setMode(LookProtocol.Mode.LOCAL);
            }
            case "manage" -> {
                if (input[1].equals("operator")) ShowcaseClient.manage(0);
                else {
                    managerProbeId = nextAdminRequest();
                    send(new LookProtocol.Manager(managerProbeId, 0));
                }
            }
            case "abandon-page" -> {
                managerProbeId = ShowcaseClient.manage(0);
                ShowcaseClient.abandonManagerRequest(managerProbeId);
            }
            case "clamped-page" -> managerProbeId = ShowcaseClient.manage(99);
            case "set-cap-raw", "set-default-mode-raw" -> {
                var policy = ShowcaseClient.policy();
                var limits = policy.limits();
                var mode = policy.defaultMode();
                boolean cap = input[0].equals("set-cap-raw");
                var expected = cap && input.length > 3 ? withUploadCap(limits, Integer.parseInt(input[3])) : limits;
                var snapshot = WireTap.manager;
                // An ordinary test peer can probe denial before fetching any page.
                int expiryDays = snapshot == null ? LookProtocol.DEFAULT_PUBLIC_LOOK_EXPIRY_DAYS : snapshot.publicLookExpiryDays();
                int maidExpiryDays = snapshot == null ? LookProtocol.DEFAULT_MAID_DEATH_LOOK_EXPIRY_DAYS : snapshot.maidDeathLookExpiryDays();
                managerProbeId = nextAdminRequest();
                send(new LookProtocol.ChangeLimits(managerProbeId, 0, expected,
                        cap ? withUploadCap(limits, Integer.parseInt(input[1])) : limits,
                        mode, cap ? mode : LookProtocol.Mode.valueOf(input[1]),
                        policy.defaultMaidMode(), policy.defaultMaidMode(), expiryDays, expiryDays,
                        maidExpiryDays, maidExpiryDays));
            }
            case "inspect-raw" -> {
                inspectionProbeId = nextAdminRequest();
                send(new LookProtocol.Inspect(inspectionProbeId, PUBLISHER, 0));
            }
            case "pull-inspection" -> send(new LookProtocol.Pull(Long.parseLong(input[1]), PUBLISHER,
                    Long.parseLong(input[2]), inspectionProbeId));
            case "revoke" -> {
                long revision = Long.parseLong(input[1]);
                if (input[2].equals("operator")) ShowcaseClient.revoke(0, PUBLISHER, revision);
                else send(new LookProtocol.Revoke(nextAdminRequest(), 0, PUBLISHER, revision));
            }
            case "pull", "pullB" -> send(new LookProtocol.Pull(Long.parseLong(input[1]),
                    input[0].equals("pull") ? PUBLISHER : VIEWER_B, Long.parseLong(input[2])));
            case "cancel" -> send(new LookProtocol.CancelPull(WireTap.CANCEL_TEST_PULL));
            case "ack" -> send(new LookProtocol.PullAck(WireTap.CANCEL_TEST_PULL, Integer.parseInt(input[1])));
            default -> throw new IllegalStateException("Unknown scenario input: " + input[0]);
        }
    }

    private static LookProtocol.Limits withUploadCap(LookProtocol.Limits limits, int bytes) {
        return new LookProtocol.Limits(limits.uploads(), bytes, limits.uploadsGlobal(), limits.uploadWindow(),
                limits.pullsPerClient(), limits.pullsGlobal(), limits.persistActions());
    }

    private static long nextAdminRequest() {
        return ADMIN_REQUESTS.incrementAndGet();
    }

    private static void send(LookProtocol.Request request) {
        ClientPlayNetworking.send(new LookProtocol.ToServer(request));
    }
}
