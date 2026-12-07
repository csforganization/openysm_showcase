package org.openysm.showcase.publication.test;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.ProjectileCapability;
import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.capability.VehicleCapability;
import org.openysm.showcase.client.entity.GeoEntity;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.gui.button.ModelButton;
import org.openysm.showcase.client.gui.button.ModIconButton;
import org.openysm.showcase.client.gui.button.PackIconButton;
import org.openysm.showcase.client.gui.PlayerModelScreen;
import org.openysm.showcase.client.gui.ShowcaseAdminScreen;
import org.openysm.showcase.client.gui.ShowcaseModeScreen;
import org.openysm.showcase.config.ExtraPlayerRenderConfig;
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
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;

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
    private static final String LOOK_MENU = "gui.openysm_showcase.showcase.";
    private static final String ADMIN_BUTTON = LOOK_MENU + "admin.title";
    private static final UUID PUBLISHER = UUIDUtil.createOfflinePlayerUUID("Publisher");
    private static final UUID VIEWER_A = UUIDUtil.createOfflinePlayerUUID("ViewerA");
    private static final UUID VIEWER_B = UUIDUtil.createOfflinePlayerUUID("ViewerB");
    private static final java.util.concurrent.atomic.AtomicLong ADMIN_REQUESTS = new java.util.concurrent.atomic.AtomicLong();
    private String role;
    private boolean stress;
    private String lastAction = "";
    private String lastState = "";
    private long managerProbeId;
    private int forwardTicks;
    private boolean forwardConsumed;
    private ServerData reconnectTarget;
    private ClientPacketListener lastConnection;
    private int connections;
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
        if (client.player == null || client.level == null || connection == null || policy == null) return;
        if (lastConnection != connection) {
            lastConnection = connection;
            connections++;
        }
        String action = Signals.read("action-" + role);
        if (!action.isEmpty() && !action.equals(lastAction)) {
            apply(action.split(" "));
            lastAction = action;
            Signals.write("applied-" + role, action);
            if (client.player == null || client.level == null) return;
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
        var failure = WireTap.failure;
        var upload = WireTap.upload;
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
        var state = new StringBuilder()
                .append("ready=1\n")
                .append("connections=").append(connections).append('\n')
                .append("serverAddress=").append(client.getCurrentServer() == null ? "" : client.getCurrentServer().ip).append('\n')
                .append("adminEntry=").append(adminEntry).append('\n')
                .append("adminScreen=").append(screen instanceof ShowcaseAdminScreen).append('\n')
                .append("sameAdminHome=").append(adminHome != null && screen == adminHome).append('\n')
                .append("publicConfirm=").append(screen instanceof ConfirmScreen && hasLabel(screen.getTitle().getContents(),
                        LOOK_MENU + "public.confirm")).append('\n')
                .append("modelMenu=").append(modelMenu).append('\n')
                .append("modelRootCards=").append(rootCards).append('\n')
                .append("directoryCardReady=").append(ClientModelManager.isServerDirectoryModel(MODEL_PATH)
                        && !ClientModelManager.isDirectoryModelDeferred(MODEL_PATH)
                        && !ClientModelManager.isModelPending(MODEL_PATH)).append('\n')
                .append("selfAtLocalCard=").append(selfCapability != null && MODEL.equals(selfCapability.getModelId())).append('\n')
                .append("favoriteLocalCard=").append(ClientModelCatalog.isFavorite(MODEL, false, favorites::containsModel)).append('\n')
                .append("favoriteDirectoryCard=").append(ClientModelCatalog.isFavorite(MODEL_PATH, true, favorites::containsModel)).append('\n')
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
                .append("settingsSource=").append(ClientModelManager.hasLocalShowcaseSource(SETTINGS_MODEL)).append('\n')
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
                .append("publisherSelectedAction=").append(publisherCapability == null ? "" : publisherCapability.getSelectedModelId()).append('\n')
                .append("forwardConsumed=").append(forwardConsumed).append('\n')
                .append("publisherBoundModel=").append(publisherCapability == null ? "" : publisherCapability.getModelId()).append('\n')
                .append("operator=").append(policy.operator()).append('\n')
                .append("uploads=").append(policy.limits().uploads()).append('\n')
                .append("serverScope=").append(policy.serverScope()).append('\n')
                .append("maxPacked=").append(policy.limits().maxPacked()).append('\n')
                .append("maxUnpacked=").append(policy.limits().maxUnpacked()).append('\n')
                .append("uploadsGlobal=").append(policy.limits().uploadsGlobal()).append('\n')
                .append("uploadWindow=").append(policy.limits().uploadWindow()).append('\n')
                .append("pullsPerClient=").append(policy.limits().pullsPerClient()).append('\n')
                .append("pullsGlobal=").append(policy.limits().pullsGlobal()).append('\n')
                .append("defaultModel=").append(policy.defaultModel()).append('\n')
                .append("defaultTexture=").append(policy.defaultTexture()).append('\n')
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
                .append("parityRadio=").append(animation == null ? "" : animation.radio()).append('\n')
                .append("paritySounds=").append(WireTap.CUSTOM_SOUNDS.get()).append('\n')
                .append("parityVehicle=").append(remote != null && remote.getVehicleModels()
                        .containsKey(Identifier.withDefaultNamespace("minecart"))).append('\n')
                .append("parityProjectile=").append(remote != null && remote.getProjectileModels()
                        .containsKey(Identifier.withDefaultNamespace("arrow"))).append('\n')
                .append("parityWidth=").append(remote == null ? 0 : remote.getModelData().getModelProperties().getWidthScale()).append('\n')
                .append("parityHeight=").append(remote == null ? 0 : remote.getModelData().getModelProperties().getHeightScale()).append('\n');
        appendAttachments(state, client, remote);
        state.append("publisherAssembly=").append(remote != null).append('\n')
                .append("viewerARenderedTexture=").append(viewerACapability != null && viewerACapability.isModelReady()
                        && viewerACapability.hasTransientModel() && viewerA != null
                        && viewerACapability.getModelId().equals("showcase:" + viewerA.sha256())
                        ? viewerACapability.getCurrentTextureName() : "").append('\n')
                .append("viewerBAssembly=").append(ShowcaseClient.remoteAssembly(VIEWER_B) != null).append('\n');
        appendAppearance(state, "publisher", publisher);
        appendAppearance(state, "viewerA", viewerA);
        appendAppearance(state, "viewerB", viewerB);
        if (stress) appendStress(state, client);
        String nextState = state.toString();
        if (!nextState.equals(lastState)) {
            lastState = nextState;
            Signals.write("state-" + role, nextState);
        }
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
        state.append("cartState=").append(attachmentState(vehicle, remote)).append('\n')
                .append("arrowState=").append(attachmentState(projectile, remote)).append('\n');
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
        var event = new MouseButtonEvent(widget.getX() + widget.getWidth() / 2.0,
                widget.getY() + widget.getHeight() / 2.0, new MouseButtonInfo(0, 0));
        if (!screen.mouseClicked(event, false)) throw new IllegalStateException("Screen did not consume widget click");
    }

    private static void appendAppearance(StringBuilder b, String prefix, LookProtocol.Appearance appearance) {
        b.append(prefix).append("Kind=").append(appearance == null ? "NONE" : appearance.kind()).append('\n');
        if (appearance == null) return;
        b.append(prefix).append("Mode=").append(appearance.mode()).append('\n')
                .append(prefix).append("Action=").append(appearance.action()).append('\n')
                .append(prefix).append("ActionStart=").append(appearance.actionStart()).append('\n')
                .append(prefix).append("ActionEnd=").append(appearance.actionEnd()).append('\n')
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
            case "walk" -> {
                forwardConsumed = false;
                forwardTicks = 3;
            }
            case "select" -> ShowcaseClient.select(MODEL, input.length > 1 && "animated".equals(input[1]) ? "§aSurface" : TEXTURE);
            case "select-shared" -> ShowcaseClient.select(SHARED_MODEL, TEXTURE);
            case "stress-limits" -> ShowcaseClient.changeLimits(0,
                    new LookProtocol.Limits(true, 8 << 20, 32 << 20, 4, 2, 2, 16));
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
            case "authored-radio" -> {
                var capability = PlayerCapability.get(Minecraft.getInstance().player).orElseThrow();
                var button = capability.getModelAssembly().getModelData().getModelProperties()
                        .getExtraAnimationButtons().get("fixture_palette");
                var form = (org.openysm.showcase.client.gui.custom.configs.RadioConfig) button.getConfigForms()[0];
                int option = 1;
                org.openysm.showcase.internal.gui.molang.MolangOption.executeForm(capability, button.getId(), 0,
                        form, option, form.getLabels().getValueAt(option));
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
            case "admin-close" -> ((ShowcaseAdminScreen) Minecraft.getInstance().gui.screen()).onClose();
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
            case "menu-close" -> Minecraft.getInstance().gui.setScreen(null);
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
                else send(new LookProtocol.Manager(nextAdminRequest(), 0));
            }
            case "abandon-page" -> {
                managerProbeId = ShowcaseClient.manage(0);
                ShowcaseClient.abandonManagerRequest(managerProbeId);
            }
            case "clamped-page" -> managerProbeId = ShowcaseClient.manage(99);
            case "enable", "disable" -> {
                var limits = WireTap.policy.limits();
                var requested = new LookProtocol.Limits(input[0].equals("enable"),
                        limits.maxPacked(), limits.maxUnpacked(), limits.uploadsGlobal(), limits.uploadWindow(),
                        limits.pullsPerClient(), limits.pullsGlobal());
                if (input[1].equals("operator")) ShowcaseClient.changeLimits(0, requested);
                else send(new LookProtocol.ChangeLimits(nextAdminRequest(), 0, requested));
            }
            case "restart-limits" -> ShowcaseClient.changeLimits(0,
                    new LookProtocol.Limits(true, 786_432, 1_572_864, 3, 2, 1, 5));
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

    private static long nextAdminRequest() {
        return ADMIN_REQUESTS.incrementAndGet();
    }

    private static void send(LookProtocol.Request request) {
        ClientPlayNetworking.send(new LookProtocol.ToServer(request));
    }
}
