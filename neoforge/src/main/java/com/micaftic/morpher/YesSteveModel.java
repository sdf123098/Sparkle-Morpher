package com.micaftic.morpher;

import com.micaftic.morpher.config.GeneralConfig;
import com.micaftic.morpher.config.ModSoundEvents;
import com.micaftic.morpher.event.YsmEventBootstrap;
import com.micaftic.morpher.util.obfuscate.Keep;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.micaftic.morpher.core.architectury.platform.Platform;
import com.micaftic.morpher.core.storage.ModelStoragePaths;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.NeoForge;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.micaftic.morpher.core.api.PlatformAPI;
import com.micaftic.morpher.core.api.config.ConfigRegistration;
import com.micaftic.morpher.core.api.config.ConfigScope;

import java.io.File;
import java.io.IOException;

/**
 * TODO:
 * 姒涙ǹ顓诲Ο鈥崇?锋惔鏃囶嚉鐏忓崬婀Ο锛勭矋閺嬭泛濮炴潪鐣屾畱閺冭泛鈧瑥姘ㄦ０鍕鏉炴垝绨?
 * 閸忚泛鐣犲Ο鈥崇?风紒鐔虹埠闁姤妲告潻娑樺弳娑撴牜鏅崥搴″鏉? */
public class YesSteveModel {

    public static final String MOD_ID = "sparkle_morpher";

    public static final Logger LOGGER = LogManager.getLogger(MOD_ID);

    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    private YesSteveModel() {
    }

    public static void init() {
        ModelStoragePaths.init(Platform.getConfigFolder().resolve(MOD_ID));
        migrateLegacyConfigDir();
        LOGGER.info("Initializing Sparkle's Morpher, platform: " + PlatformAPI.getPlatformName());
        try {
            RuntimeAccelerationLoader.init();
        } catch (IOException e) {
            LOGGER.error("Failed to initialize native lib", e);
        }
        if (!RuntimeAccelerationLoader.isAvailable()) {
            LOGGER.error(getErrorMessage());
        } else {
            initConfig();
        }
        NeoForge.EVENT_BUS.addListener(com.micaftic.morpher.client.event.NeoClientShutdownEvent::onClientStopping);
        YsmEventBootstrap.register();
    }

    /** One-time backward-compat: move legacy config dir (config/yes_steve_model from Fox/YSM) to config/sparkle_morpher. */
    private static void migrateLegacyConfigDir() {
        try {
            java.nio.file.Path cfg = Platform.getConfigFolder();
            java.nio.file.Path neu = cfg.resolve(MOD_ID);
            java.nio.file.Path legacy = cfg.resolve("yes_steve_model");
            if (!java.nio.file.Files.exists(neu) && java.nio.file.Files.isDirectory(legacy)) {
                java.nio.file.Files.move(legacy, neu);
                LOGGER.info("Migrated legacy config dir {} -> {}", legacy, neu);
            }
        } catch (Exception e) {
            LOGGER.warn("Legacy config dir migration skipped: {}", e.toString());
        }
    }

    @SuppressWarnings({"deprecation", "removal"})
    private static void initConfig() {
        File oldConfig = Platform.getConfigFolder().resolve("sparkle_morpher-common.toml").toFile();
        if (oldConfig.isFile()) {
            File file2 = Platform.getConfigFolder().resolve("sparkle_morpher-client.toml").toFile();
            if (!file2.isFile()) {
                oldConfig.renameTo(file2);
            } else {
                oldConfig.delete();
            }
        }
        ConfigRegistration.register(MOD_ID, ConfigScope.CLIENT, GeneralConfig.buildSpec());
        if (!PlatformAPI.isServer()) {
            // MC 26.x: DeferredRegister.register now requires (String, Supplier) args
            // ModSoundEvents.REGISTER.register("", () -> SoundEvent.createVariableRangeEvent(com.micaftic.morpher.core.api.resource.ResourceApi.nativeId(MOD_ID, "")));
        }
    }

    @Keep
    public static boolean isAvailable() {
        return RuntimeAccelerationLoader.isAvailable();
    }

    public static boolean isOnAndroid() {
        return RuntimeAccelerationLoader.isOnAndroid();
    }
    public static void sendUnavailableMessage() {
        if (PlatformAPI.isServer()) {
            return;
        }
        try {
            Class.forName("com.micaftic.morpher.neoforge.YesSteveModelNeoForgeClient")
                    .getMethod("sendUnavailableMessage")
                    .invoke(null);
        } catch (ReflectiveOperationException e) {
            LOGGER.warn("Failed to send unavailable message on client", e);
        }
    }

    public static Component getUnavailableComponent() {
        return RuntimeAccelerationLoader.getErrorComponent();
    }

    public static String getErrorMessage() {
        return RuntimeAccelerationLoader.getErrorMessage();
    }
}
