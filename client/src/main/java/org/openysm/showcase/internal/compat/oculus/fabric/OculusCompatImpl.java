package org.openysm.showcase.internal.compat.oculus.fabric;

import net.fabricmc.loader.api.FabricLoader;

public final class OculusCompatImpl {
    private static final boolean IRIS_LOADED = FabricLoader.getInstance().isModLoaded("iris");

    private OculusCompatImpl() {
    }

    public static boolean isLoaded() {
        return IRIS_LOADED;
    }

    public static boolean isPBRActive() {
        return IRIS_LOADED && IrisHolder.shadowPass();
    }

    public static void updatePBRState() {
    }

    public static boolean isShaderPackInUse() {
        return IRIS_LOADED && IrisHolder.shaderPackInUse();
    }

    public static boolean isRenderingShadowPass() {
        return IRIS_LOADED && IrisHolder.shadowPass();
    }

    private static final class IrisHolder {
        private static final Class<?> API;
        private static final java.lang.reflect.Method INSTANCE;
        private static final java.lang.reflect.Method SHADER_PACK;
        private static final java.lang.reflect.Method SHADOW_PASS;

        static {
            Class<?> api = null;
            java.lang.reflect.Method instance = null, shaderPack = null, shadowPass = null;
            try {
                api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                instance = api.getMethod("getInstance");
                shaderPack = api.getMethod("isShaderPackInUse");
                shadowPass = api.getMethod("isRenderingShadowPass");
            } catch (ReflectiveOperationException | LinkageError ignored) {
                // Optional; Blaze3D drawing itself does not require Iris.
            }
            API = api;
            INSTANCE = instance;
            SHADER_PACK = shaderPack;
            SHADOW_PASS = shadowPass;
        }

        private static boolean check(java.lang.reflect.Method method) {
            if (INSTANCE == null || method == null) return false;
            try {
                return Boolean.TRUE.equals(method.invoke(API.cast(INSTANCE.invoke(null))));
            } catch (ReflectiveOperationException | LinkageError ignored) {
                return false;
            }
        }

        static boolean shaderPackInUse() { return check(SHADER_PACK); }
        static boolean shadowPass() { return check(SHADOW_PASS); }
    }
}
