package com.micaftic.morpher.forge;

import com.micaftic.morpher.client.core.MinecraftCoreSceneHost;
import com.micaftic.morpher.client.core.CoreCompatibilityProviders;
import com.micaftic.morpher.client.core.CoreQueryFunctions;
import com.micaftic.morpher.client.core.MinecraftHostSnapshotSampler;
import com.micaftic.morpher.core.compat.cosmeticarmorreworked.CosmeticArmorHelper;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.GameShuttingDownEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;

import java.util.stream.Collectors;

/** Independent client lifecycle bridge registered by the client initializer. */
@SuppressWarnings("deprecation")
public final class CoreSceneForgeLifecycle {
    private static boolean registered;

    private CoreSceneForgeLifecycle() {
    }

    public static synchronized void register(IEventBus modBus) {
        if (registered) return;
        registered = true;
        MinecraftHostSnapshotSampler.registerCompatibilityPresence(id -> ModList.get().isLoaded(id));
        CoreCompatibilityProviders.registerAll();
        MinecraftHostSnapshotSampler.registerEquipmentProvider((entity, slot) -> {
            EquipmentSlot mcSlot = EquipmentSlot.valueOf(slot.name());
            ItemStack stack = switch (mcSlot) {
                case HEAD, CHEST, LEGS, FEET -> CosmeticArmorHelper.getArmorItem(entity, mcSlot);
                default -> entity.getItemBySlot(mcSlot);
            };
            return new CoreQueryFunctions.Equipment(
                    BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(),
                    stack.isEmpty(),
                    stack.getMaxDamage(),
                    stack.getDamageValue(),
                    stack.getTags().map(tag -> tag.location().toString())
                            .collect(Collectors.toUnmodifiableSet()));
        });
        modBus.addListener(CoreSceneForgeLifecycle::reloadListeners);
        MinecraftForge.EVENT_BUS.addListener(CoreSceneForgeLifecycle::tick);
        MinecraftForge.EVENT_BUS.addListener(CoreSceneForgeLifecycle::frame);
        MinecraftForge.EVENT_BUS.addListener(CoreSceneForgeLifecycle::hud);
        MinecraftForge.EVENT_BUS.addListener(CoreSceneForgeLifecycle::join);
        MinecraftForge.EVENT_BUS.addListener(CoreSceneForgeLifecycle::disconnect);
        MinecraftForge.EVENT_BUS.addListener(CoreSceneForgeLifecycle::stop);
    }

    private static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            MinecraftCoreSceneHost.drive();
        }
    }

    private static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            MinecraftCoreSceneHost.drive();
        }
    }

    private static void hud(RenderGuiEvent.Post event) {
        MinecraftCoreSceneHost.renderDiagnostics(event.getGuiGraphics());
    }

    private static void join(ClientPlayerNetworkEvent.LoggingIn event) {
        MinecraftCoreSceneHost.invalidate("Forge join");
    }

    private static void disconnect(ClientPlayerNetworkEvent.LoggingOut event) {
        MinecraftCoreSceneHost.invalidate("Forge disconnect");
    }

    private static void stop(GameShuttingDownEvent event) {
        MinecraftCoreSceneHost.invalidate("Forge stopping");
    }

    private static void reloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resources ->
                MinecraftCoreSceneHost.invalidate("Forge resource reload"));
    }
}
