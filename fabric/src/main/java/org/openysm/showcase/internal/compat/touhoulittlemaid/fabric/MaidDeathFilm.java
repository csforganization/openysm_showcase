package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.openysm.showcase.publication.server.ShowcaseServer;

import java.util.List;
import java.util.UUID;

/** The film carries only proof of identity, not the saved appearance itself. */
public final class MaidDeathFilm {
    private static final String PROOF = "openysm_showcase:maid_death";
    private static final Identifier FILM = Identifier.fromNamespaceAndPath(MaidIntegration.MOD_ID, "film");

    private MaidDeathFilm() {}

    public static void mark(Entity entity, ItemStack film) {
        if (!(entity instanceof TamableAnimal maid) || maid.isAlive() || !isFilm(film)) return;
        UUID token = ShowcaseServer.maidDeathFilmToken(maid);
        if (token != null) CustomData.update(DataComponents.CUSTOM_DATA, film,
                data -> data.putString(PROOF, maid.getUUID() + "/" + token));
    }

    public static void revived(Entity entity, List<ItemStack> inputs) {
        if (inputs != null) inputs.stream().filter(MaidDeathFilm::isFilm).findFirst()
                .ifPresent(film -> revived(entity, film));
    }

    public static void revived(Entity entity, ItemStack film) {
        if (!(entity instanceof TamableAnimal maid) || !isFilm(film)) return;
        CustomData data = film.get(DataComponents.CUSTOM_DATA);
        if (data == null) return;
        String proof = data.copyTag().getStringOr(PROOF, "");
        if (proof.length() != 73 || proof.charAt(36) != '/') return;
        UUID subject, token;
        try {
            subject = UUID.fromString(proof.substring(0, 36));
            token = UUID.fromString(proof.substring(37));
        } catch (IllegalArgumentException ignored) {
            return;
        }
        ShowcaseServer.maidRevivedFromFilm(maid, subject, token);
    }

    private static boolean isFilm(ItemStack item) {
        return FILM.equals(BuiltInRegistries.ITEM.getKey(item.getItem()));
    }
}
