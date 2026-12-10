package org.openysm.showcase.client.animation.condition;

import org.openysm.showcase.util.EquipmentUtil;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;

import java.util.Locale;
import java.util.Optional;

public class ConditionSwing {

    private static final String EMPTY = "";

    private final int preSize;

    private final String idPre;

    private final String tagPre;

    private final String extraPre;

    private final ObjectOpenHashSet<Identifier> idTest = new ObjectOpenHashSet<>();

    private final ReferenceArrayList<TagKey<Item>> tagTest = new ReferenceArrayList<>();

    private final ObjectOpenHashSet<ItemUseAnimation> extraTests = new ObjectOpenHashSet<>();

    private final ObjectOpenHashSet<String> innerTest = new ObjectOpenHashSet<>();

    public ConditionSwing(InteractionHand hand) {
        if (hand == InteractionHand.MAIN_HAND) {
            this.idPre = "swing$";
            this.tagPre = "swing#";
            this.extraPre = "swing:";
            this.preSize = 6;
            return;
        }
        this.idPre = "swing_offhand$";
        this.tagPre = "swing_offhand#";
        this.extraPre = "swing_offhand:";
        this.preSize = 14;
    }

    public void addTest(String name) {
        if (name.length() <= this.preSize) {
            return;
        }
        String strSubstring = name.substring(this.preSize);
        if (name.startsWith(this.idPre) && (Identifier.tryParse(strSubstring) != null)) {
            this.idTest.add(Identifier.parse(strSubstring));
        }
        if (name.startsWith(this.tagPre) && (Identifier.tryParse(strSubstring) != null)) {
            this.tagTest.add(TagKey.create(Registries.ITEM, Identifier.parse(strSubstring)));
        }
        if (!name.startsWith(this.extraPre) || strSubstring.equals(ItemUseAnimation.NONE.name().toLowerCase(Locale.US))) {
            return;
        }
        Optional<ItemUseAnimation> optional = EquipmentUtil.getItemUseAnimationByName(strSubstring);
        optional.ifPresent(extraTests::add);
        this.innerTest.add(name);
    }

    public String doTest(LivingEntity entity, InteractionHand hand) {
        return doTest(entity.getItemInHand(hand));
    }

    public String doTest(ItemStack stack) {
        if (stack.isEmpty()) {
            return EMPTY;
        }
        String result = doIdTest(stack);
        if (!result.isEmpty()) {
            return result;
        }
        result = doTagTest(stack);
        if (!result.isEmpty()) {
            return result;
        }
        return InnerClassify.testExtra(this.extraPre, stack, this.innerTest, this.extraTests);
    }

    private String doIdTest(ItemStack stack) {
        if (this.idTest.isEmpty()) {
            return EMPTY;
        }
        Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (key != null && this.idTest.contains(key)) {
            return this.idPre + key;
        }
        return EMPTY;
    }

    private String doTagTest(ItemStack stack) {
        if (this.tagTest.isEmpty()) {
            return EMPTY;
        }
        return this.tagTest.stream().filter(stack::is).findFirst()
                .map(tagKey -> this.tagPre + tagKey.location()).orElse(EMPTY);
    }
}
