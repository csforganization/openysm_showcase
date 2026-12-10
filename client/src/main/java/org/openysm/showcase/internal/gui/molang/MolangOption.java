package org.openysm.showcase.internal.gui.molang;

import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.IntegratedHostPolicy;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.resource.GeckoLibCache;
import org.openysm.showcase.molang.parser.ParseException;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SRequestExecuteMolangPacket;
import org.openysm.showcase.resource.models.forms.AbstractConfig;
import org.openysm.showcase.resource.models.forms.RadioConfig;
import org.apache.commons.lang3.BooleanUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.openysm.showcase.internal.gui.Option;
import net.minecraft.client.Minecraft;

import java.util.function.Consumer;

public final class MolangOption {

    private MolangOption() {
    }

    public static Option<Boolean> ofBoolean(String title, String description, AnimatableEntity<?> animatable, String groupId, int formIndex, AbstractConfig form) {
        String expr = form.getValue();
        boolean[] cache = new boolean[]{false};
        evaluate(animatable, expr, s -> cache[0] = toFloat(s) > 0.0f);
        return new LiveOption<>(title, description, () -> cache[0], v -> {
            cache[0] = v;
            executeForm(animatable, groupId, formIndex, form, v ? 1 : 0, expr + "=" + (v ? "1" : "0"));
        });
    }

    public static Option<Double> ofDouble(String title, String description, AnimatableEntity<?> animatable, String groupId, int formIndex, AbstractConfig form) {
        String expr = form.getValue();
        double[] cache = new double[]{0.0};
        evaluate(animatable, expr, s -> cache[0] = toFloat(s));
        return new LiveOption<>(title, description, () -> cache[0], v -> {
            cache[0] = v;
            executeForm(animatable, groupId, formIndex, form, v.floatValue(), expr + "=" + v);
        });
    }

    public static Option<Integer> ofIndex(String title, String description, AnimatableEntity<?> animatable, String groupId, int formIndex, RadioConfig form) {
        int[] cache = new int[]{0};
        evaluate(animatable, form.getValue(), s -> cache[0] = Math.round(toFloat(s)));
        return new LiveOption<>(title, description, () -> cache[0], v -> {
            int idx = Math.max(0, Math.min(form.getLabels().size() - 1, v));
            cache[0] = idx;
            executeForm(animatable, groupId, formIndex, form, idx, form.getLabels().getValueAt(idx));
        });
    }

    private static float toFloat(String s) {
        if (s == null || "null".equals(s)) return 0.0f;
        if (NumberUtils.isParsable(s)) return Float.parseFloat(s);
        Boolean b = BooleanUtils.toBooleanObject(s);
        return b != null && b ? 1.0f : 0.0f;
    }

    private static void evaluate(AnimatableEntity<?> animatable, String expr, Consumer<String> consumer) {
        try {
            animatable.executeExpression(ShowcaseModels.parseConfiguration(animatable, expr), true, false, consumer);
        } catch (ParseException e) {
            OpenYsmShowcase.LOGGER.error(e);
        }
    }

    public static void executeForm(AnimatableEntity<?> animatable, String groupId, int formIndex,
                                   AbstractConfig form, float input, String expr) {
        try {
            var value = ShowcaseModels.parseConfiguration(animatable, expr);
            if (ShowcaseModels.applyConfiguration(animatable, value, groupId, formIndex, form, input)) return;
            animatable.executeExpression(value, true, false, null);
            // The V1 receiver accepts this relay only from the integrated host's memory connection.
            var listener = Minecraft.getInstance().getConnection();
            if (listener != null && listener.getConnection().isMemoryConnection()
                    && !GeckoLibCache.isRoamingVariableAssignment(expr) && YSMChannelClientImpl.isClientConnected()
                    && IntegratedHostPolicy.legacyFormRelayAllowed()) {
                YSMChannelClientImpl.sendToServer(new C2SRequestExecuteMolangPacket(expr, animatable.getEntity().getId()));
            }
        } catch (ParseException e) {
            OpenYsmShowcase.LOGGER.error(e);
        }
    }
}
