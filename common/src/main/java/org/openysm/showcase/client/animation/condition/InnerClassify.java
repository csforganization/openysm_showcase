package org.openysm.showcase.client.animation.condition;

import net.minecraft.tags.ItemTags;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouLittleMaidCompat;
import org.openysm.showcase.internal.compat.slashblade.SlashBladeCompat;
import org.openysm.showcase.util.ItemTagsConstants;
import net.minecraft.world.item.*;

import java.util.Locale;
import java.util.Set;

public class InnerClassify {

    private static final String EMPTY = "";

    public static boolean matchesType(ItemStack stack, String type) {
        ItemUseAnimation animation = stack.getUseAnimation();
        if (isModernSpear(stack, animation)) return type.equals("lance");
        return type.equals(getLegacyItemType(stack)) || type.equals(animation.name().toLowerCase(Locale.ROOT));
    }

    static String testExtra(String prefix, ItemStack stack, Set<String> innerTests, Set<ItemUseAnimation> extraTests) {
        if (innerTests.isEmpty() && extraTests.isEmpty()) {
            return EMPTY;
        }

        ItemUseAnimation animation = stack.getUseAnimation();
        if (isModernSpear(stack, animation)) {
            String lance = prefix + "lance";
            if (innerTests.contains(lance)) {
                return lance;
            }
            // Vanilla SPEAR is a distinct weapon. Legacy :spear is the trident slot.
            return EMPTY;
        }

        String itemType = getLegacyItemType(stack);
        if ("spear".equals(itemType) || (itemType.isEmpty() && animation == ItemUseAnimation.TRIDENT)) {
            String trident = prefix + "trident";
            if (innerTests.contains(trident)) {
                return trident;
            }
            itemType = "spear";
        }
        if (!itemType.isEmpty() && innerTests.contains(prefix + itemType)) {
            return prefix + itemType;
        }
        return extraTests.contains(animation) ? prefix + animation.name().toLowerCase(Locale.US) : EMPTY;
    }

    private static boolean isModernSpear(ItemStack stack, ItemUseAnimation animation) {
        return stack.is(ItemTags.SPEARS) || animation == ItemUseAnimation.SPEAR;
    }

    private static String getLegacyItemType(ItemStack itemStack) {
        Item item = itemStack.getItem();
        if (SlashBladeCompat.isSlashBladeItem(itemStack)) {
            return "slashblade";
        }
        if (itemStack.is(ItemTagsConstants.SWORDS)) {
            return "sword";
        }
        if (item instanceof MaceItem || itemStack.is(ItemTagsConstants.MACE)) {
            return "mace";
        }
        if (TouhouLittleMaidCompat.isMaidItem(item)) {
            return "gohei";
        }
        if ((item instanceof AxeItem) || itemStack.is(ItemTagsConstants.AXES)) {
            return "axe";
        }
        if (itemStack.is(ItemTagsConstants.PICKAXES)) {
            return "pickaxe";
        }
        if ((item instanceof ShovelItem) || itemStack.is(ItemTagsConstants.SHOVELS)) {
            return "shovel";
        }
        if ((item instanceof HoeItem) || itemStack.is(ItemTagsConstants.HOES)) {
            return "hoe";
        }
        if ((item instanceof ShieldItem) || itemStack.is(ItemTagsConstants.SHIELDS)) {
            return "shield";
        }
        if ((item instanceof CrossbowItem) || itemStack.is(ItemTagsConstants.CROSSBOWS)) {
            return "crossbow";
        }
        if ((item instanceof BowItem) || itemStack.is(ItemTagsConstants.BOWS)) {
            return "bow";
        }
        if ((item instanceof FishingRodItem) || itemStack.is(ItemTagsConstants.FISHING_RODS)) {
            return "fishing_rod";
        }
        if ((item instanceof TridentItem) || itemStack.is(ItemTagsConstants.TRIDENTS)) {
            return "spear";
        }
        if (itemStack.is(ItemTagsConstants.PIKE)) {
            return "lance";
        }
        if ((item instanceof ThrowablePotionItem) || itemStack.is(ItemTagsConstants.THROWABLE_POTION)) {
            return "throwable_potion";
        }
        return "";
    }
}