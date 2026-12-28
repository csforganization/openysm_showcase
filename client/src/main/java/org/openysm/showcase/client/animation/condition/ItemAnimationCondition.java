package org.openysm.showcase.client.animation.condition;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import org.openysm.showcase.util.EquipmentUtil;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/** Compile a hand slot once. Return the original clip key, including shorthand resource names. */
abstract class ItemAnimationCondition {
    private final String slot;
    private final String empty;
    private final Map<Identifier, String> items = new HashMap<>();
    private final ArrayList<Tag> tags = new ArrayList<>();
    private final Map<String, String> types = new HashMap<>();
    private final Map<ItemUseAnimation, String> animations = new EnumMap<>(ItemUseAnimation.class);

    ItemAnimationCondition(String slot, String empty) {
        this.slot = slot;
        this.empty = empty;
    }

    public void addTest(String name) {
        int offset = slot.length();
        if (name.length() <= offset + 1 || !name.startsWith(slot)) return;
        switch (name.charAt(offset)) {
            case '$', '#' -> {
                String key = name.substring(offset + 1);
                Identifier id = Identifier.tryParse(key);
                if (id == null) return;
                if (name.charAt(offset) == '#') {
                    // Preserve the author's order when a stack belongs to multiple tags.
                    tags.add(new Tag(TagKey.create(Registries.ITEM, id), name));
                } else if (key.indexOf(':') >= 0) {
                    items.put(id, name);
                } else {
                    items.putIfAbsent(id, name);
                }
            }
            case ':' -> {
                String type = name.substring(offset + 1);
                if ("none".equalsIgnoreCase(type)) return;
                types.put(type, name);
                EquipmentUtil.getItemUseAnimationByName(type).ifPresent(animation -> animations.put(animation, name));
            }
        }
    }

    public String doTest(LivingEntity entity, InteractionHand hand) {
        return doTest(entity.getItemInHand(hand));
    }

    public String doTest(ItemStack stack) {
        if (stack.isEmpty()) return empty;
        if (!items.isEmpty()) {
            String match = items.get(BuiltInRegistries.ITEM.getKey(stack.getItem()));
            if (match != null) return match;
        }
        for (int i = 0; i < tags.size(); i++) {
            Tag tag = tags.get(i);
            if (stack.is(tag.key())) return tag.clip();
        }
        return InnerClassify.testExtra(stack, types, animations);
    }

    private record Tag(TagKey<Item> key, String clip) {}
}
