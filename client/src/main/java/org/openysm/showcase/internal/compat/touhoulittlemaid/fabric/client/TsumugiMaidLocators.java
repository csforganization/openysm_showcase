package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import org.openysm.showcase.geckolib3.core.processor.IBone;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoBone;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

/** Adapts existing animated bone chains to Tsumugi's public locator contracts. */
public final class TsumugiMaidLocators {
    private static final String PREFIX = TsumugiMaidRenderAccess.PACKAGE + "geckolib3.";

    private TsumugiMaidLocators() {}

    static Class<?> modelInterface() { return Types.MODEL; }

    public static Object createModel(AnimatedGeoModel model) {
        Map<String, List<?>> groups = Map.of(
                "headBones", chain(model.headBones()),
                "leftHandBones", chain(model.leftHandBones()),
                "rightHandBones", chain(model.rightHandBones()),
                "extraLeftHandBones", model.rightHandChain().stream().map(TsumugiMaidLocators::chain).toList(),
                "extraRightHandBones", model.leftHandChains().stream().map(TsumugiMaidLocators::chain).toList(),
                "leftWaistBones", chain(model.leftWaistBones()),
                "rightWaistBones", chain(model.rightWaistBones()),
                "backpackBones", chain(model.backpackBones()),
                "tacPistolBones", chain(model.tacPistolBones()),
                "tacRifleBones", chain(model.tacRifleBones()));
        return proxy(Types.MODEL, (self, method, args) -> groups.getOrDefault(method.getName(), List.of()));
    }

    private static List<?> chain(List<IBone> bones) {
        return bones.stream().map(bone -> ((AnimatedGeoBone) bone).getTouhouMaidBone()).toList();
    }

    public static Object createBone(AnimatedGeoBone bone) {
        return proxy(Types.BONE, (self, method, args) -> switch (method.getName()) {
            case "getRotationX" -> bone.getRotationX();
            case "getRotationY" -> bone.getRotationY();
            case "getRotationZ" -> bone.getRotationZ();
            case "getPositionX" -> bone.getPositionX();
            case "getPositionY" -> bone.getPositionY();
            case "getPositionZ" -> bone.getPositionZ();
            case "getScaleX" -> bone.childBonesAreHiddenToo() ? 0.0f : bone.getScaleX();
            case "getScaleY" -> bone.childBonesAreHiddenToo() ? 0.0f : bone.getScaleY();
            case "getScaleZ" -> bone.childBonesAreHiddenToo() ? 0.0f : bone.getScaleZ();
            case "getPivotX" -> bone.getPivotX();
            case "getPivotY" -> bone.getPivotY();
            case "getPivotZ" -> bone.getPivotZ();
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private static Object proxy(Class<?> type, InvocationHandler handler) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> self == args[0];
                    case "hashCode" -> System.identityHashCode(self);
                    case "toString" -> "Showcase " + type.getSimpleName();
                    default -> throw new UnsupportedOperationException(method.getName());
                };
            }
            return handler.invoke(self, method, args);
        });
    }

    private static final class Types {
        static final Class<?> MODEL = load("geo.animated.ILocationModel");
        static final Class<?> BONE = load("core.processor.ILocationBone");

        private static Class<?> load(String name) {
            try {
                return Class.forName(PREFIX + name, false, TsumugiMaidLocators.class.getClassLoader());
            } catch (ClassNotFoundException e) {
                throw new IllegalStateException("Missing Tsumugi locator interface " + name, e);
            }
        }
    }
}
