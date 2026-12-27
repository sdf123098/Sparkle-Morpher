package com.micaftic.morpher.client.animation.condition;

import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;

@SuppressWarnings("deprecation")
public class ConditionPassenger {

    private static final String EMPTY = "";

    private final ObjectOpenHashSet<ResourceLocation> idTest = new ObjectOpenHashSet<>();

    private final ReferenceArrayList<TagKey<EntityType<?>>> tagTest = new ReferenceArrayList<>();

    private final String idPre;
    private final String tagPre;

    public ConditionPassenger() {
        this.idPre = "passenger$";
        this.tagPre = "passenger#";
    }

    public void doTest(String name) {
        int preSize = this.idPre.length();
        if (name.length() <= preSize) {
            return;
        }
        String strSubstring = name.substring(preSize);
        if (name.startsWith(this.idPre) && com.micaftic.morpher.util.ResourcePathUtil.isValidPath(strSubstring)) {
            this.idTest.add(new ResourceLocation(strSubstring));
        }
        if (!name.startsWith(this.tagPre) || !com.micaftic.morpher.util.ResourcePathUtil.isValidPath(strSubstring)) {
            return;
        }
        this.tagTest.add(TagKey.create(Registries.ENTITY_TYPE, new ResourceLocation(strSubstring)));
    }

    public String doTest(LivingEntity entity) {
        Entity firstPassenger = entity.getFirstPassenger();
        if (firstPassenger == null || !firstPassenger.isAlive()) {
            return EMPTY;
        }
        String result = doIdTest(firstPassenger);
        if (result.isEmpty()) {
            return doTagTest(firstPassenger);
        }
        return result;
    }

    private String doIdTest(Entity entity) {
        ResourceLocation key;
        if (!this.idTest.isEmpty() && (key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType())) != null && this.idTest.contains(key)) {
            return this.idPre + key;
        }
        return EMPTY;
    }

    private String doTagTest(Entity entity) {
        if (this.tagTest.isEmpty()) {
            return EMPTY;
        }
        return this.tagTest.stream().filter(tagKey -> entity.getType().is(tagKey)).findFirst().map(tagKey2 -> this.tagPre + tagKey2.location()).orElse(EMPTY);
    }
}
