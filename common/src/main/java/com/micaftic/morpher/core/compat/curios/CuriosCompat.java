package com.micaftic.morpher.core.compat.curios;

import com.micaftic.morpher.client.core.HostMolangSink;
import com.micaftic.morpher.core.api.resource.ResourceApi;
import com.micaftic.morpher.core.architectury.platform.Platform;
import com.micaftic.morpher.util.ThreadLocalItemTagSets;
import dev.spm.core.scene.MolangValue;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.apache.commons.lang3.StringUtils;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

/**
 * Pure-reflection compatibility for Curios API (5.x LazyOptional on 1.20.1 Forge and 9.x-18.x Optional on 1.21.1+ NeoForge).
 */
public final class CuriosCompat {
    private static final String MOD_ID = "curios";
    private static final String API_CLASS = "top.theillusivec4.curios.api.CuriosApi";
    private static final String HANDLER_CLASS = "top.theillusivec4.curios.api.type.capability.ICuriosItemHandler";
    private static final String SLOT_RESULT_CLASS = "top.theillusivec4.curios.api.SlotResult";

    private static final boolean LOADED = detectLoaded();
    private static final Method GET_INVENTORY;
    private static final Method FIND_CURIOS;
    private static final Method SLOT_STACK;

    static {
        Method getInv = null, findCurios = null, slotStack = null;
        if (LOADED) {
            try {
                ClassLoader cl = CuriosCompat.class.getClassLoader();
                Class<?> api = Class.forName(API_CLASS, false, cl);
                getInv = api.getMethod("getCuriosInventory", LivingEntity.class);
                Class<?> handler = Class.forName(HANDLER_CLASS, false, cl);
                findCurios = handler.getMethod("findCurios", String[].class);
                Class<?> result = Class.forName(SLOT_RESULT_CLASS, false, cl);
                slotStack = result.getMethod("stack");
            } catch (Throwable ignored) {
                getInv = null;
                findCurios = null;
                slotStack = null;
            }
        }
        GET_INVENTORY = getInv;
        FIND_CURIOS = findCurios;
        SLOT_STACK = slotStack;
    }

    private CuriosCompat() {
    }

    private static boolean detectLoaded() {
        try {
            return Platform.isModLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLoaded() {
        return LOADED && GET_INVENTORY != null && FIND_CURIOS != null && SLOT_STACK != null;
    }

    private static List<?> findSlotResults(LivingEntity livingEntity, String slot) {
        if (!isLoaded() || livingEntity == null || StringUtils.isEmpty(slot)) {
            return List.of();
        }
        try {
            Object raw = GET_INVENTORY.invoke(null, livingEntity);
            Object handler = null;
            if (raw instanceof Optional<?> opt) {
                handler = opt.orElse(null);
            } else if (raw != null) {
                // Forge 1.20.1 LazyOptional<ICuriosItemHandler>
                Method resolve = raw.getClass().getMethod("resolve");
                if (resolve.invoke(raw) instanceof Optional<?> opt) {
                    handler = opt.orElse(null);
                }
            }
            if (handler == null) {
                return List.of();
            }
            Object list = FIND_CURIOS.invoke(handler, (Object) new String[]{slot});
            return list instanceof List<?> l ? l : List.of();
        } catch (Throwable ignored) {
            return List.of();
        }
    }

    public static ItemStack getFirstItemInSlot(LivingEntity livingEntity, String slot) {
        for (Object result : findSlotResults(livingEntity, slot)) {
            try {
                if (SLOT_STACK.invoke(result) instanceof ItemStack stack && !stack.isEmpty()) {
                    return stack;
                }
            } catch (Throwable ignored) {
            }
        }
        return ItemStack.EMPTY;
    }

    public static boolean hasItemInSlot(LivingEntity livingEntity, String slot, ReferenceOpenHashSet<Item> set) {
        if (set == null || set.isEmpty()) {
            return false;
        }
        for (Object result : findSlotResults(livingEntity, slot)) {
            try {
                if (SLOT_STACK.invoke(result) instanceof ItemStack stack && !stack.isEmpty() && set.contains(stack.getItem())) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public static boolean hasTaggedItemInSlot(LivingEntity livingEntity, String slot, List<TagKey<Item>> list) {
        if (list == null || list.isEmpty()) {
            return false;
        }
        for (Object result : findSlotResults(livingEntity, slot)) {
            try {
                if (SLOT_STACK.invoke(result) instanceof ItemStack stack && !stack.isEmpty()) {
                    for (TagKey<Item> tag : list) {
                        if (stack.is(tag)) {
                            return true;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public static boolean hasNoTaggedItemInSlot(LivingEntity entity, String slot, List<TagKey<Item>> list) {
        if (list == null || list.isEmpty()) {
            return false;
        }
        for (Object result : findSlotResults(entity, slot)) {
            try {
                if (SLOT_STACK.invoke(result) instanceof ItemStack stack && !stack.isEmpty()) {
                    boolean all = true;
                    for (TagKey<Item> tag : list) {
                        if (!stack.is(tag)) {
                            all = false;
                            break;
                        }
                    }
                    if (all) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public static void registerCuriosItems(HostMolangSink binding) {
        binding.function("has_any_curios", (event, args) -> {
            if (!isLoaded() || !(event.getAnimatable().getEntity() instanceof LivingEntity living) || args.isEmpty()) {
                return MolangValue.bool(false);
            }
            String slot = textArg(args, 0);
            if (StringUtils.isEmpty(slot)) return MolangValue.bool(false);
            ReferenceOpenHashSet<Item> itemSet = ThreadLocalItemTagSets.ITEM_SET.get();
            itemSet.clear();
            for (int i = 1; i < args.size(); i++) {
                Identifier id = ResourceApi.parseNative(textArg(args, i));
                if (id == null) return MolangValue.bool(false);
                BuiltInRegistries.ITEM.get(id).ifPresent(ref -> itemSet.add(ref.value()));
            }
            return MolangValue.bool(hasItemInSlot(living, slot, itemSet));
        });
        binding.function("has_any_curios_with_all_tags", (event, args) -> {
            if (!isLoaded() || !(event.getAnimatable().getEntity() instanceof LivingEntity living) || args.size() < 2) {
                return MolangValue.bool(false);
            }
            String slot = textArg(args, 0);
            if (StringUtils.isEmpty(slot)) return MolangValue.bool(false);
            ReferenceArrayList<TagKey<Item>> tags = parseTags(args);
            return tags == null ? MolangValue.bool(false) : MolangValue.bool(hasNoTaggedItemInSlot(living, slot, tags));
        });
        binding.function("has_any_curios_with_any_tag", (event, args) -> {
            if (!isLoaded() || !(event.getAnimatable().getEntity() instanceof LivingEntity living) || args.size() < 2) {
                return MolangValue.bool(false);
            }
            String slot = textArg(args, 0);
            if (StringUtils.isEmpty(slot)) return MolangValue.bool(false);
            ReferenceArrayList<TagKey<Item>> tags = parseTags(args);
            return tags == null ? MolangValue.bool(false) : MolangValue.bool(hasTaggedItemInSlot(living, slot, tags));
        });
        binding.var("dump_curios", event -> MolangValue.missing());
    }

    private static ReferenceArrayList<TagKey<Item>> parseTags(List<MolangValue> args) {
        ReferenceArrayList<TagKey<Item>> list = ThreadLocalItemTagSets.TAG_KEY_LIST.get();
        list.size(args.size() - 1);
        for (int i = 1; i < args.size(); i++) {
            Identifier tagId = ResourceApi.parseNative(textArg(args, i));
            if (tagId == null) {
                return null;
            }
            list.set(i - 1, TagKey.create(Registries.ITEM, tagId));
        }
        return list;
    }

    private static String textArg(List<MolangValue> args, int idx) {
        if (idx >= args.size()) return "";
        return args.get(idx) instanceof MolangValue.TextValue tv ? tv.value() : "";
    }
}
