package org.openysm.showcase.publication.client;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.fabric.client.PlayerCapabilityClientStore;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.ClientOnlySelection;
import org.openysm.showcase.client.entity.GeoEntity;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.client.animation.molang.ShowcaseStateValues;
import org.openysm.showcase.publication.LookProtocol.Playback;
import java.util.function.Consumer;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.model.ModelAssemblyFactory;
import org.openysm.showcase.client.upload.UploadManager;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.builder.ILoopType;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.resource.GeckoLibCache;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.resource.YSMClientMapper;
import org.openysm.showcase.resource.models.forms.AbstractConfig;
import org.openysm.showcase.resource.models.forms.CheckboxConfig;
import org.openysm.showcase.resource.models.forms.RadioConfig;
import org.openysm.showcase.resource.models.forms.RangeConfig;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.publication.LookProtocol;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Binds validated showcase assemblies without inserting them into the user model catalog. */
@Environment(EnvType.CLIENT)
public final class ShowcaseModels {
    private static final Map<PlayerCapability, LookProtocol.Appearance> APPLIED = new WeakHashMap<>();
    private static final Map<PlayerCapability, StateBinding> BOUND_STATE = new WeakHashMap<>();

    private record StateBinding(ModelAssembly assembly, long generation, long revision, Playback playback) {}

    private ShowcaseModels() {}

    public static boolean hasLocalSource(String id) {
        return ClientModelManager.hasLocalShowcaseSource(id);
    }

    public static ModelAssembly assemble(RawYsmModel raw) {
        try (var names = StringPool.limitPublished()) {
            return ModelAssemblyFactory.buildAssembly(YSMClientMapper.buildPublishedBundle(raw), false);
        }
    }

    public static void release(ModelAssembly assembly) {
        ClientModelManager.releaseModelAssembly(assembly);
    }

    public static void applyLocal(String model, String texture, boolean remember) {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        if (remember && (hasLocalSource(model) || BundledModels.contains(model))) ClientOnlySelection.save(model, texture);
        ClientModelManager.requestDirectoryModel(model);
        PlayerCapability.get(player).ifPresent(cap -> {
            cap.setForceDisabled(false);
            if (!model.equals(cap.getModelId()) || !cap.isModelInitialized()) {
                cap.clearModelSwitch();
                cap.initModelWithTexture(model, texture);
            } else if (!texture.equals(cap.currentTextureName)) {
                cap.setCurrentTexture(texture);
            }
        });
    }

    static void bindOwn(LookProtocol.Appearance look, @Nullable String source, @Nullable ModelAssembly packed) {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        if (look.kind() == LookProtocol.Kind.CUSTOM) {
            var assembly = source == null ? packed : ClientModelManager.getLocalPlayerModelContext(source).orElse(null);
            if (assembly != null) PlayerCapability.get(player).ifPresent(cap -> bind(cap, look, assembly,
                    source == null ? "showcase:" + look.sha256() : source, source == null));
        } else {
            var assembly = directoryAssembly(look.model());
            if (assembly != null) PlayerCapability.get(player).ifPresent(cap -> bind(cap, look, assembly, look.model(), false));
            else if (!replacement(look) || applied(player) == null && look.kind() == LookProtocol.Kind.DEFAULT) {
                applyLocal(look.model(), look.texture(), false);
            }
        }
    }

    private static boolean isOwnReady(LookProtocol.Appearance look) {
        var player = Minecraft.getInstance().player;
        if (player == null) return false;
        var cap = PlayerCapability.get(player).orElse(null);
        if (cap == null || !cap.isModelReady()) return false;
        if (look.kind() == LookProtocol.Kind.DIRECTORY) return !cap.hasTransientModel() && look.model().equals(cap.getModelId());
        if (look.kind() != LookProtocol.Kind.CUSTOM) return false;
        String source = ShowcaseClient.localPublicationSource(look);
        return source != null ? !cap.hasTransientModel() && source.equals(cap.getModelId())
                : cap.hasTransientModel() && ("showcase:" + look.sha256()).equals(cap.getModelId());
    }

    public static void applyOwnPrivateState(Playback state) {
        var player = Minecraft.getInstance().player;
        if (player != null) PlayerCapability.get(player).ifPresent(cap -> applyState(cap, -1, state));
    }

    private static Playback playback(LookProtocol.Appearance look) {
        return new Playback(look.action(), look.actionStart(), look.actionEnd(), false, look.values(),
                look.actionHold(), look.actionResumed());
    }

    private static void applyState(PlayerCapability cap, long revision, Playback state) {
        if (!cap.isModelReady()) return;
        var assembly = cap.getModelAssembly();
        StateBinding previous = BOUND_STATE.get(cap);
        boolean sameBinding = previous != null && previous.assembly() == assembly && previous.generation() == cap.showcaseGeneration() && previous.revision() == revision;
        if (sameBinding && previous.playback().equals(state)) return;
        cap.awaitAsyncResult();
        if (!cap.isModelReady() || cap.getModelAssembly() != assembly) return;
        BOUND_STATE.put(cap, new StateBinding(assembly, cap.showcaseGeneration(), revision, state));
        if (!sameBinding || !previous.playback().values().equals(state.values())) cap.setShowcaseValues(state.values());
        if (sameBinding && previous.playback().start() == state.start()
                && previous.playback().action().equals(state.action()) && previous.playback().hold() == state.hold()) return;
        long clock = cap.getEntity().level().getLevelData().getGameTime();
        if (ShowcaseStateValues.canStartSelected(state, clock)) {
            cap.requestShowcaseAction(state, playerWrites(cap, assembly, revision, false));
        } else {
            cap.clearModelSwitch();
        }
    }

    static void clearOwnRuntime(Player player) {
        if (player == null) return;
        PlayerCapability.get(player).ifPresent(cap -> {
            APPLIED.remove(cap);
            if (BOUND_STATE.remove(cap) != null) {
                cap.awaitAsyncResult();
                cap.setShowcaseValues(Map.of());
                cap.clearModelSwitch();
            }
            if (cap.hasTransientModel()) {
                cap.awaitAsyncResult();
                cap.resetModel();
            }
        });
    }

    public static void clearRemote(UUID owner) {
        var client = Minecraft.getInstance();
        if (client.level == null) return;
        clearRemote(client.level.getPlayerInAnyDimension(owner));
    }

    public static void clearRemote(Player player) {
        if (player == null || player == Minecraft.getInstance().player) return;
        PlayerCapabilityClientStore.existing(player).ifPresent(cap -> {
            boolean replaced = APPLIED.remove(cap) != null;
            boolean stateBound = BOUND_STATE.remove(cap) != null;
            if (replaced || stateBound || cap.hasTransientModel()) {
                cap.awaitAsyncResult();
                cap.resetModel();
            }
        });
    }

    static boolean replacement(LookProtocol.Appearance look) {
        return look.mode() == LookProtocol.Mode.PUBLIC && (look.kind() == LookProtocol.Kind.CUSTOM
                || look.kind() == LookProtocol.Kind.DIRECTORY);
    }

    static @Nullable LookProtocol.Appearance applied(@Nullable Player player) {
        if (player == null || player.isRemoved()) return null;
        var cap = PlayerCapabilityClientStore.existing(player).orElse(null);
        return cap == null || !cap.isModelReady() ? null : APPLIED.get(cap);
    }

    private static @Nullable ModelAssembly directoryAssembly(String model) {
        if (!ClientModelCatalog.isDirectoryKey(model)) return null;
        return ClientModelManager.getAppearanceModelContext(model).orElse(null);
    }

    private static boolean bind(PlayerCapability cap, LookProtocol.Appearance look, ModelAssembly assembly,
                                String model, boolean transientBody) {
        var previous = APPLIED.get(cap);
        boolean modelChanged = cap.getModelAssembly() != assembly || !cap.isModelReady() || !cap.isModelInitialized()
                || !model.equals(cap.getModelId()) || cap.hasTransientModel() != transientBody;
        boolean textureChanged = look != previous && !look.texture().isEmpty() && !look.texture().equals(cap.currentTextureName);
        if (cap.getEntity() != Minecraft.getInstance().player && (modelChanged || textureChanged)
                && !worldTextureReady(assembly, look.texture(), true)) {
            // A new skin in the same revision must not stall updates to the animation already playing.
            if (!modelChanged && previous != null && previous.revision() == look.revision()) {
                applyState(cap, look.revision(), playback(look));
            }
            return false;
        }
        if (modelChanged || look != previous) cap.awaitAsyncResult();
        if (modelChanged) {
            cap.clearModelSwitch();
            if (transientBody) cap.initTransientWithTexture(model, assembly, look.texture());
            else cap.initModelWithTexture(model, look.texture());
        } else if (textureChanged) {
            cap.setCurrentTexture(look.texture());
        }
        cap.setForceDisabled(false);
        if (!cap.isModelReady() || cap.getModelAssembly() != assembly) return false;
        applyState(cap, look.revision(), playback(look));
        APPLIED.put(cap, look);
        return true;
    }

    static boolean worldTextureReady(ModelAssembly assembly, String texture, boolean request) {
        return UploadManager.prepareWorldTexture(assembly.getAnimationBundle().textureForRender(texture), request);
    }

    /** Called only at a real world submit seam, after the normal player visibility check. */
    public static boolean prepareWorldAppearance(Player player) {
        if (player == Minecraft.getInstance().player) return !ShowcaseClient.isLocalVanilla();
        LookProtocol.Appearance look = ShowcaseClient.appearance(player.getUUID());
        if (look == null) {
            PlayerCapability.get(player).ifPresent(cap -> ClientModelManager.requestDirectoryModel(cap.getModelId()));
            return true;
        }
        if (look.kind() == LookProtocol.Kind.VANILLA || look.kind() == LookProtocol.Kind.FORCED_VANILLA) return false;
        boolean custom = look.kind() == LookProtocol.Kind.CUSTOM;
        ShowcaseClient.observe(player);
        var assembly = custom ? ShowcaseClient.remoteAssembly(player) : directoryAssembly(look.model());
        PlayerCapability cap = PlayerCapability.get(player).orElse(null);
        if (cap == null) return false;
        if (assembly != null && bind(cap, look, assembly, custom ? "showcase:" + look.sha256() : look.model(), custom)) return true;
        var shown = applied(player);
        if (shown != null && (replacement(look) || (shown.kind() == look.kind() && shown.revision() == look.revision()
                && shown.model().equals(look.model()) && (assembly != null || ClientModelManager.isDirectoryModelDeferred(look.model()))))) {
            return true;
        }
        var policy = ShowcaseClient.policy();
        String model = policy == null ? "default" : policy.defaultModel();
        String texture = policy == null ? "" : policy.defaultTexture();
        var fallback = directoryAssembly(model);
        if (fallback == null) return false;
        if (!cap.isModelReady() || cap.getModelAssembly() != fallback || !model.equals(cap.getModelId()) || cap.hasTransientModel()) {
            if (!worldTextureReady(fallback, texture, true)) return false;
            cap.awaitAsyncResult();
            cap.clearModelSwitch();
            cap.initModelWithTexture(model, texture);
        }
        cap.setForceDisabled(false);
        return cap.isModelReady();
    }

    static void applyModelEvent(Player player, LookProtocol.Appearance look, float[] arguments) {
        PlayerCapability.get(player).ifPresent(cap -> {
            if (player == Minecraft.getInstance().player) {
                if (!isOwnReady(look)) return;
            } else {
                var applied = APPLIED.get(cap);
                if (applied == null || applied.revision() != look.revision()) return;
                if (look.kind() == LookProtocol.Kind.CUSTOM && !cap.hasTransientModel()) return;
            }
            executePlayerEvent(cap, FloatArrayList.wrap(arguments), look);
        });
    }

    static void applyFormAction(Player player, LookProtocol.Appearance look, LookProtocol.FormInput action) {
        PlayerCapability.get(player).ifPresent(cap -> {
            LookProtocol.Appearance applied = APPLIED.get(cap);
            if (applied == null || applied.revision() != look.revision() || !cap.isModelReady()) return;
            ModelAssembly assembly = cap.getModelAssembly();
            if (look.kind() == LookProtocol.Kind.CUSTOM) {
                if (!cap.hasTransientModel() || assembly != ShowcaseClient.remoteAssembly(player)) return;
            } else if (look.kind() != LookProtocol.Kind.DIRECTORY || cap.hasTransientModel()
                    || !look.model().equals(cap.getModelId())) {
                return;
            }
            executePublishedForm(cap, assembly, action);
        });
    }

    static void applyMaidForm(ShowcaseMaidAnimatable maid, LookProtocol.FormInput action) {
        executePublishedForm(maid, maid.getModelAssembly(), action);
    }

    private static void executePublishedForm(GeoEntity<?> entity, ModelAssembly assembly, LookProtocol.FormInput action) {
        String source = formSource(findForm(assembly, action.buttonId(), action.index()), action.input());
        if (source == null) return;
        var parser = GeckoLibCache.getMolangParser();
        try {
            IValue expression = parser.parsePublishedExpression(source, false);
            entity.executeExpression(evaluator -> entity.getModelAssembly() == assembly
                    ? expression.evalSafe(evaluator) : null, true, false, null);
        } finally {
            GeckoLibCache.releaseParser(parser);
        }
    }

    private static AbstractConfig findForm(ModelAssembly assembly, String buttonId, int index) {
        if (assembly == null || index < 0) return null;
        var button = assembly.getModelData().getModelProperties().getExtraAnimationButtons().get(buttonId);
        if (button == null) return null;
        AbstractConfig[] forms = button.getConfigForms();
        return index < forms.length ? forms[index] : null;
    }

    static String formSource(AbstractConfig form, float input) {
        if (form instanceof RadioConfig radio) {
            int option = (int) input;
            if (option != input || option < 0 || option >= LookPackage.MAX_FORM_OPTIONS
                    || option >= radio.getLabels().size()) return null;
            return radio.getLabels().getValueAt(option);
        }
        if (form instanceof CheckboxConfig && (input == 0 || input == 1)) {
            return form.getValue() + "=" + (int) input;
        }
        if (form instanceof RangeConfig range && Float.isFinite(input)
                && input >= Math.min(range.getMin(), range.getMax())
                && input <= Math.max(range.getMin(), range.getMax())) {
            return form.getValue() + "=" + Float.toString(input);
        }
        return null;
    }

    public static void applyLocalAction(String action, long elapsedTicks) {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        PlayerCapability.get(player).ifPresent(cap -> {
            cap.awaitAsyncResult();
            if (action.isEmpty()) {
                cap.clearModelSwitch();
            } else {
                long clock = player.level().getLevelData().getGameTime();
                Playback state = new Playback(action, clock - elapsedTicks, -1, false, Map.of(), false, elapsedTicks > 0);
                cap.requestShowcaseAction(state, playerWrites(cap, cap.getModelAssembly(), -1, false));
            }
        });
    }

    public static void executePlayerEvent(CustomPlayerEntity entity, FloatArrayList arguments) {
        executePlayerEvent(entity, arguments, null);
    }

    private static void executePlayerEvent(CustomPlayerEntity entity, FloatArrayList arguments, LookProtocol.Appearance look) {
        IValue expression = entity.selectedSyncExpression(arguments);
        ModelAssembly assembly = entity.getModelAssembly();
        if (expression == null || assembly == null) return;
        Consumer<Map<String, Object>> publish = playerWrites(entity, assembly, look == null ? -1 : look.revision(), false);
        entity.executeExpression(evaluator -> {
            if (entity.getModelAssembly() != assembly || (look != null && !isCurrentEvent(entity, look))) return null;
            return ShowcaseStateValues.evaluate(evaluator, () -> expression.evalSafe(evaluator), publish);
        }, true, false, null);
    }

    private static boolean isCurrentEvent(CustomPlayerEntity entity, LookProtocol.Appearance look) {
        var current = ShowcaseClient.appearance(look.player());
        return current != null && current.revision() == look.revision();
    }

    private static Consumer<Map<String, Object>> playerWrites(CustomPlayerEntity entity, ModelAssembly assembly,
                                                               long revision, boolean configuration) {
        if (!(entity instanceof PlayerCapability) || entity.getEntity() != Minecraft.getInstance().player) return null;
        return writes -> Minecraft.getInstance().execute(() -> {
            if (entity.getEntity() != Minecraft.getInstance().player || entity.getModelAssembly() != assembly) return;
            var current = ShowcaseClient.appearance(entity.getEntity().getUUID());
            if (revision >= 0 ? current != null && current.revision() == revision && isOwnReady(current)
                    : ShowcaseClient.isLocalOverride() && ShowcaseClient.mode() != LookProtocol.Mode.PUBLIC) {
                ShowcaseClient.sendValues(writes, configuration);
            }
        });
    }

    /** A downloaded model keeps the same execution limits when an editor opens its controls. */
    public static IValue parseConfiguration(AnimatableEntity<?> model, String source)
            throws org.openysm.showcase.molang.parser.ParseException {
        if (!(model instanceof GeoEntity<?> geo) || !geo.hasTransientModel()
                || !geo.getModelId().startsWith("showcase:")) return GeckoLibCache.parseSimpleExpression(source);
        var parser = GeckoLibCache.getMolangParser();
        try {
            return parser.parsePublishedExpression(source, false);
        } finally {
            GeckoLibCache.releaseParser(parser);
        }
    }

    /** Evaluates once on the editor and relays the live form and its bounded state values. */
    public static boolean applyConfiguration(AnimatableEntity<?> model, IValue value, String buttonId, int formIndex,
                                             AbstractConfig expectedForm, float input) {
        boolean enabled = ShowcaseClient.animationStateEnabled();
        var client = Minecraft.getInstance();
        if (model instanceof ShowcaseMaidAnimatable maid) {
            var assembly = maid.getModelAssembly();
            var look = ShowcaseMaidClient.peekLook(maid.getEntity());
            if (look == null || look.assembly() != assembly || !ShowcaseMaidClient.canEditCosmetics(maid)
                    || findForm(assembly, buttonId, formIndex) != expectedForm) return true;
            String source = formSource(expectedForm, input);
            if (source == null) return true;
            boolean publiclyShared = ShowcaseMaidClient.shouldSendCosmetics(maid);
            if (publiclyShared && !GeckoLibCache.isRoamingVariableAssignment(source)) {
                try {
                    ShowcaseMaidClient.sendForm(maid, new LookProtocol.FormInput(buttonId, formIndex, input));
                } catch (IllegalArgumentException ignored) {
                    return true;
                }
            }
            Consumer<Map<String, Object>> publish = publiclyShared || enabled ? changed -> client.execute(() -> {
                if (matchesMaidLook(maid, look)) ShowcaseMaidClient.sendValues(maid, changed, true);
            }) : null;
            maid.executeExpression(evaluator -> matchesMaidLook(maid, look) && ShowcaseMaidClient.canEditCosmetics(maid)
                    ? ShowcaseStateValues.evaluate(evaluator, () -> value.evalSafe(evaluator), publish) : null, true, false, null);
            return true;
        }
        if (!(model instanceof CustomPlayerEntity player) || model.getEntity() != client.player || !ShowcaseClient.isLocalOverride()) return false;
        var assembly = player.getModelAssembly();
        var look = ShowcaseClient.mode() == LookProtocol.Mode.PUBLIC ? ShowcaseClient.appearance(client.player.getUUID()) : null;
        if (look != null && !isOwnReady(look)) return true;
        String source = findForm(assembly, buttonId, formIndex) == expectedForm ? formSource(expectedForm, input) : null;
        if (look != null && source != null && !GeckoLibCache.isRoamingVariableAssignment(source)) {
            try {
                ShowcaseClient.sendFormAction(new LookProtocol.FormInput(buttonId, formIndex, input));
            } catch (IllegalArgumentException ignored) {
                // The editor still evaluates the local form.
            }
        }
        Consumer<Map<String, Object>> publish = (look != null || enabled) && source != null
                ? playerWrites(player, assembly, look == null ? -1 : look.revision(), true) : null;
        model.executeExpression(evaluator -> player.getModelAssembly() == assembly
                && (look == null || isCurrentEvent(player, look))
                ? ShowcaseStateValues.evaluate(evaluator, () -> value.evalSafe(evaluator), publish) : null, true, false, null);
        return true;
    }

    private static boolean matchesMaidLook(ShowcaseMaidAnimatable maid, ShowcaseMaidClient.RenderLook look) {
        var current = ShowcaseMaidClient.peekLook(maid.getEntity());
        return current != null && current.revision() == look.revision() && current.model().equals(look.model())
                && current.assembly() == look.assembly() && maid.getModelAssembly() == look.assembly();
    }

    /** Returns false for the existing server-catalog action path. */
    public static boolean playSelectedAction(String action) {
        var player = Minecraft.getInstance().player;
        if (player == null || !(ShowcaseClient.isLocalOverride() || ShowcaseClient.available()
                || ShowcaseClient.isLocalVanilla())) return false;
        if (ShowcaseClient.isLocalVanilla() || ShowcaseClient.isServerForced()) return true;
        var cap = PlayerCapability.get(player).orElse(null);
        if (cap == null) return true;
        if (action.isEmpty()) {
            if (!ShowcaseClient.sendAction("", 0, false)) applyLocalAction("", 0);
        } else if (cap.isModelReady()) {
            var animation = cap.getAnimation(action);
            if (animation != null) {
                boolean hold = animation.loop == ILoopType.EDefaultLoopTypes.HOLD_ON_LAST_FRAME;
                int ticks = (hold || animation.loop == ILoopType.EDefaultLoopTypes.PLAY_ONCE) && Float.isFinite(animation.animationLength)
                        ? Math.max(1, Math.min(LookProtocol.MAX_ACTION_TICKS, (int) Math.ceil(animation.animationLength))) : 0;
                if (!ShowcaseClient.sendAction(action, ticks, hold && ticks > 0)) applyLocalAction(action, 0);
            }
        }
        return true;
    }
}
