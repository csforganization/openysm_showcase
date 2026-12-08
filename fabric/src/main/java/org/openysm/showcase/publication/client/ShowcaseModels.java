package org.openysm.showcase.publication.client;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.fabric.client.PlayerCapabilityClientStore;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.ClientOnlySelection;
import org.openysm.showcase.client.entity.GeoEntity;
import org.openysm.showcase.client.gui.custom.AbstractConfig;
import org.openysm.showcase.client.gui.custom.configs.CheckboxConfig;
import org.openysm.showcase.client.gui.custom.configs.RadioConfig;
import org.openysm.showcase.client.gui.custom.configs.RangeConfig;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.model.ModelAssemblyFactory;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.builder.ILoopType;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.storage.VariableStorage;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.resource.GeckoLibCache;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.resource.YSMClientMapper;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.publication.LookProtocol;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.LinkedHashMap;
import java.util.regex.Pattern;

/** Binds validated showcase assemblies without inserting them into the user model catalog. */
@Environment(EnvType.CLIENT)
public final class ShowcaseModels {
    private static final Map<PlayerCapability, LookProtocol.Appearance> APPLIED = new WeakHashMap<>();
    private static final Pattern SCALAR_NAME = Pattern.compile("[a-z_][a-z0-9_]{0,31}");

    private ShowcaseModels() {}

    public static boolean hasLocalSource(String id) {
        return ClientModelManager.hasLocalShowcaseSource(id);
    }

    public static RawYsmModel localSource(String id) throws IOException {
        return ClientModelManager.readLocalShowcaseSource(id);
    }

    public static ModelAssembly assemble(RawYsmModel raw) {
        try (var names = StringPool.limitPublished()) {
            return ModelAssemblyFactory.buildAssembly(YSMClientMapper.buildPublishedBundle(raw), false, false);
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

    static void applyOwnRuntime(LookProtocol.Appearance look, ModelAssembly assembly) {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        PlayerCapability.get(player).ifPresent(cap -> {
            String id = "showcase:" + look.sha256();
            if (!cap.hasTransientModel() || cap.getModelAssembly() != assembly || !id.equals(cap.getModelId())) {
                cap.awaitAsyncResult();
                cap.initTransientWithTexture(id, assembly, look.texture());
                cap.setShowcaseValues(look.values());
            } else if (!look.texture().isEmpty() && !look.texture().equals(cap.currentTextureName)) {
                cap.setCurrentTexture(look.texture());
            }
            cap.setForceDisabled(false);
        });
    }

    static void restoreOwnValues(LookProtocol.Appearance look) {
        var player = Minecraft.getInstance().player;
        if (player != null) PlayerCapability.get(player).ifPresent(cap -> cap.setShowcaseValues(look.values()));
    }

    static void clearOwnRuntime(Player player) {
        if (player == null) return;
        PlayerCapability.get(player).ifPresent(cap -> {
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
            APPLIED.remove(cap);
            cap.awaitAsyncResult();
            cap.setShowcaseValues(Map.of());
            if (cap.hasTransientModel()) cap.resetModel();
        });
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
        if (look.kind() != LookProtocol.Kind.CUSTOM && !ClientModelCatalog.isDirectoryKey(look.model())) return false;
        if (look.kind() == LookProtocol.Kind.CUSTOM) ShowcaseClient.observe(player);
        ModelAssembly assembly = look.kind() == LookProtocol.Kind.CUSTOM ? ShowcaseClient.remoteAssembly(player) : null;
        boolean ready = look.kind() == LookProtocol.Kind.CUSTOM ? assembly != null
                : BundledModels.contains(look.model()) ? ClientModelManager.getModelContext(look.model()).isPresent()
                : !ClientModelManager.requestDirectoryModel(look.model());
        var policy = ShowcaseClient.policy();
        String model = ready ? look.model() : policy == null || !ClientModelCatalog.isDirectoryKey(policy.defaultModel())
                ? "default" : policy.defaultModel();
        String texture = ready ? look.texture() : policy == null ? "default" : policy.defaultTexture();
        if (!ready && look.kind() == LookProtocol.Kind.CUSTOM) ClientModelManager.requestDirectoryModel(model);
        PlayerCapability cap = PlayerCapability.get(player).orElse(null);
        if (cap == null) return false;
        long clock = player.level().getLevelData().getGameTime();
        LookProtocol.Appearance previous = APPLIED.get(cap);
        boolean modelChanged = assembly != null
                ? cap.getModelAssembly() != assembly || !cap.hasTransientModel()
                : !model.equals(cap.getModelId()) || cap.hasTransientModel() || !cap.isModelInitialized();
        boolean actionExpired = ready && look.actionEnd() > 0 && clock >= look.actionEnd() && cap.isModelSwitching();
        // The world renderer may have already started an animation of the previous model or state.
        if (modelChanged || (ready ? look != previous : previous != null) || actionExpired) cap.awaitAsyncResult();
        if (modelChanged) {
            cap.clearModelSwitch();
            if (assembly != null) cap.initTransientWithTexture("showcase:" + look.sha256(), assembly, texture);
            else cap.initModelWithTexture(model, texture);
        } else if (look != previous && ready) {
            cap.setCurrentTexture(texture);
        }
        cap.setForceDisabled(false);
        if (ready && (modelChanged || look != previous)) {
            cap.setShowcaseValues(look.values());
            boolean actionChanged = modelChanged || previous == null || look.actionStart() != previous.actionStart()
                    || !look.action().equals(previous.action());
            if (actionChanged) applyAction(cap, look.action(), Math.max(0, clock - look.actionStart()), look.actionEnd(), clock);
            APPLIED.put(cap, look);
        } else if (!ready && previous != null) {
            cap.setShowcaseValues(Map.of());
            APPLIED.remove(cap);
        }
        if (actionExpired) cap.clearModelSwitch();
        return true;
    }

    static void applyModelEvent(Player player, LookProtocol.Appearance look, float[] arguments) {
        PlayerCapability.get(player).ifPresent(cap -> {
            if (player == Minecraft.getInstance().player) {
                if (!cap.isModelReady()) return;
            } else {
                var applied = APPLIED.get(cap);
                if (applied == null || applied.revision() != look.revision()) return;
                if (look.kind() == LookProtocol.Kind.CUSTOM && !cap.hasTransientModel()) return;
            }
            cap.executeAnimationExpression(FloatArrayList.wrap(arguments));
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
        if (player != null) PlayerCapability.get(player).ifPresent(cap -> applyAction(cap, action, elapsedTicks, -1, 0));
    }

    private static void applyAction(PlayerCapability cap, String action, long elapsedTicks, long end, long clock) {
        if (action.isEmpty() || (end > 0 && clock >= end) || cap.getModelAssembly() == null) cap.clearModelSwitch();
        else cap.requestModelSwitch(action, elapsedTicks);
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

    /** Own model controls keep their immediate execution and scalar snapshots. */
    public static boolean applyConfiguration(AnimatableEntity<?> model, IValue value, String buttonId, int formIndex,
                                             AbstractConfig expectedForm, float input) {
        var client = Minecraft.getInstance();
        if (model instanceof ShowcaseMaidAnimatable maid) {
            var assembly = maid.getModelAssembly();
            if (!ShowcaseMaidClient.canEditCosmetics(maid) || findForm(assembly, buttonId, formIndex) != expectedForm) return true;
            String source = formSource(expectedForm, input);
            if (source == null) return true;
            if (ShowcaseMaidClient.shouldSendCosmetics(maid) && !GeckoLibCache.isRoamingVariableAssignment(source)) {
                try {
                    ShowcaseMaidClient.sendForm(maid, new LookProtocol.FormInput(buttonId, formIndex, input));
                } catch (IllegalArgumentException ignored) {
                    return true;
                }
            }
            IValue apply = publishScalarWrites(value, changed -> {
                if (maid.getModelAssembly() == assembly) ShowcaseMaidClient.sendValues(maid, changed);
            });
            maid.executeExpression(evaluator -> maid.getModelAssembly() == assembly && ShowcaseMaidClient.canEditCosmetics(maid)
                    ? apply.evalSafe(evaluator) : null, true, false, null);
            return true;
        }
        if (model.getEntity() != client.player || !ShowcaseClient.isLocalOverride()) return false;
        var assembly = model instanceof GeoEntity<?> entity ? entity.getModelAssembly() : null;
        IValue command = value;
        if (ShowcaseClient.mode() == LookProtocol.Mode.PUBLIC) {
            if (findForm(assembly, buttonId, formIndex) == expectedForm) {
                String source = formSource(expectedForm, input);
                if (source != null && !GeckoLibCache.isRoamingVariableAssignment(source)) {
                    LookProtocol.FormInput action;
                    try {
                        action = new LookProtocol.FormInput(buttonId, formIndex, input);
                    } catch (IllegalArgumentException ignored) {
                        action = null;
                    }
                    if (action != null) ShowcaseClient.sendFormAction(action);
                }
            }
            command = publishScalarWrites(value, changed -> {
                if (client.player == model.getEntity() && model instanceof GeoEntity<?> entity
                        && entity.getModelAssembly() == assembly) ShowcaseClient.sendValues(changed);
            });
        }
        model.executeExpression(command, true, false, null);
        return true;
    }

    private static IValue publishScalarWrites(IValue value, java.util.function.Consumer<Map<String, Float>> publish) {
        return evaluator -> {
            if (!(evaluator.entity() instanceof IContext<?> context)
                    || !(context.scopedStorage() instanceof VariableStorage storage)) return value.evalSafe(evaluator);
            var changed = new LinkedHashMap<String, Float>();
            Object result = storage.captureScalarWrites(() -> value.evalSafe(evaluator), (name, number) -> {
                String field = StringPool.getString(name);
                if (field == null || !SCALAR_NAME.matcher(field).matches() || "roaming".equals(field)
                        || !Float.isFinite(number) || Math.abs(number) > 1_000_000) return;
                String key = "v." + field;
                if (changed.size() < LookProtocol.MAX_VALUES || changed.containsKey(key)) changed.put(key, number);
            });
            if (!changed.isEmpty()) Minecraft.getInstance().execute(() -> publish.accept(changed));
            return result;
        };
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
            cap.clearModelSwitch();
            ShowcaseClient.sendAction("", 0);
        } else if (cap.getModelAssembly() != null) {
            var animation = cap.getAnimation(action);
            if (animation != null) {
                cap.requestModelSwitch(action);
                int ticks = animation.loop == ILoopType.EDefaultLoopTypes.PLAY_ONCE && Float.isFinite(animation.animationLength)
                        ? Math.max(1, Math.min(LookProtocol.MAX_ACTION_TICKS, (int) Math.ceil(animation.animationLength))) : 0;
                ShowcaseClient.sendAction(action, ticks);
            }
        }
        return true;
    }
}
