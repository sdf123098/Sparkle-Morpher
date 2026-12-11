package com.micaftic.morpher.core.compat.firstperson;

import com.micaftic.morpher.core.architectury.platform.Platform;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * First-person Model (tr7zw, mod id {@code firstpersonmodel}) bridge.
 *
 * <p>FPM renders the player's <em>real</em> model in the first-person pass. SPM only renders its model
 * in that pass when a compat reports first person as active
 * ({@code ReplacePlayerRenderEvent}: {@code !isFirstPerson(cap) || FirstPersonCompat.isFirstPersonActive()}),
 * so leaving this at {@code false} while FPM is installed made the custom model disappear the moment the
 * camera switched to first person.</p>
 *
 * <p>The mod's own API is looked up reflectively; when no API is found the camera type is the only
 * signal, which is exactly the case where FPM is on (it is a first-person-only mod).</p>
 */
public final class FirstPersonCompat {

    private static final String[] MOD_IDS = {"firstpersonmodel", "firstperson-model", "firstperson"};
    private static final String API_CLASS = "dev.tr7zw.firstperson.api.FirstPersonAPI";

    private static volatile boolean resolved;
    private static volatile boolean loaded;
    private static volatile Method isEnabledMethod;
    private static volatile Object apiInstance;
    private static volatile Method cameraDistanceMethod;

    private FirstPersonCompat() {
    }

    public static boolean isLoaded() {
        resolve();
        return loaded;
    }

    public static boolean isFirstPersonActive() {
        if (!isLoaded()) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.options == null
                || minecraft.options.getCameraType() != CameraType.FIRST_PERSON) {
            return false;
        }
        Boolean enabled = modEnabled();
        return enabled == null || enabled;
    }

    public static boolean shouldHideHead() {
        return isFirstPersonActive();
    }

    public static void setCameraDistance(float distance) {
        Method method = cameraDistance();
        Object api = apiInstance;
        if (method == null || api == null) {
            return;
        }
        try {
            method.invoke(api, distance);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // FPM versions without a camera hook keep their own default.
        }
    }

    // ------------------------------------------------------------------ reflection

    private static Boolean modEnabled() {
        resolve();
        Method method = isEnabledMethod;
        Object api = apiInstance;
        if (method == null || api == null) {
            return null;
        }
        try {
            Object value = method.invoke(api);
            return value instanceof Boolean flag ? flag : null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static Method cameraDistance() {
        resolve();
        return cameraDistanceMethod;
    }

    private static void resolve() {
        if (resolved) {
            return;
        }
        synchronized (FirstPersonCompat.class) {
            if (resolved) {
                return;
            }
            loaded = anyModLoaded();
            if (loaded) {
                bindApi();
            }
            resolved = true;
        }
    }

    private static boolean anyModLoaded() {
        for (String id : MOD_IDS) {
            try {
                if (Platform.isModLoaded(id)) {
                    return true;
                }
            } catch (RuntimeException ignored) {
                // Fall through to the remaining ids.
            }
        }
        return false;
    }

    private static void bindApi() {
        try {
            Class<?> apiClass = Class.forName(API_CLASS, false, FirstPersonCompat.class.getClassLoader());
            apiInstance = apiClass.getMethod("getInstance").invoke(null);
            if (apiInstance == null) {
                return;
            }
            for (Method method : apiClass.getMethods()) {
                String name = method.getName().toLowerCase(Locale.ROOT);
                if (method.getParameterCount() == 0 && method.getReturnType() == boolean.class
                        && (name.contains("enabled") || name.contains("active"))) {
                    isEnabledMethod = method;
                } else if (method.getParameterCount() == 1
                        && method.getParameterTypes()[0] == float.class
                        && name.contains("camera")) {
                    cameraDistanceMethod = method;
                }
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // No public API in this FPM build: camera type alone decides.
        }
    }
}
