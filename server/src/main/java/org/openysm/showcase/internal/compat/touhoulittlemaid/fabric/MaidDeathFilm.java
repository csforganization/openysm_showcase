package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric;

import org.openysm.showcase.OpenYsmShowcase;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.openysm.showcase.publication.server.ShowcaseServer;

import java.util.function.BiConsumer;
import java.util.UUID;

/** The film carries only proof of identity, not the saved appearance itself. */
public final class MaidDeathFilm {
    private static final String PROOF = "openysm_showcase:maid_death";
    private static final Identifier FILM = Identifier.fromNamespaceAndPath(MaidIntegration.NAMESPACE, "film");

    private static final Identifier PHOTO = Identifier.fromNamespaceAndPath(MaidIntegration.NAMESPACE, "photo");

    private MaidDeathFilm() {}

    public static void register() {
        if (!MaidIntegration.supported()) return;
        try {
            var event = Class.forName("com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent");
            event.getMethod("registerCarrierCallbacks", BiConsumer.class, BiConsumer.class).invoke(null,
                    (BiConsumer<TamableAnimal, ItemStack>) MaidDeathFilm::recall,
                    (BiConsumer<TamableAnimal, ItemStack>) MaidDeathFilm::revived);
        } catch (NoSuchMethodException ignored) {
            // Early Liequan versions have no operator recall. Native film revival still works.
        } catch (ReflectiveOperationException | LinkageError error) {
            OpenYsmShowcase.LOGGER.warn("Liequan carrier callbacks unavailable", error);
        }
    }

    private static void recall(TamableAnimal maid, ItemStack photo) {
        if (!PHOTO.equals(BuiltInRegistries.ITEM.getKey(photo.getItem()))) return;
        writeProof(maid, photo, ShowcaseServer.recalledMaidToken(maid));
    }

    public static void mark(Entity entity, ItemStack film) {
        if (!(entity instanceof TamableAnimal maid) || maid.isAlive() || !isFilm(film)) return;
        writeProof(maid, film, ShowcaseServer.maidDeathFilmToken(maid));
    }

    private static void writeProof(TamableAnimal maid, ItemStack film, UUID token) {
        if (token != null) CustomData.update(DataComponents.CUSTOM_DATA, film,
                data -> data.putString(PROOF, maid.getUUID() + "/" + token));
    }

    public static void revived(Entity entity, ItemStack film) {
        if (!(entity instanceof TamableAnimal maid)) return;
        boolean photo = PHOTO.equals(BuiltInRegistries.ITEM.getKey(film.getItem()));
        if (!isFilm(film) && !photo) return;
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
        if (photo && !subject.equals(maid.getUUID())) return;
        ShowcaseServer.maidRevivedFromFilm(maid, subject, token);
    }

    private static boolean isFilm(ItemStack item) {
        return FILM.equals(BuiltInRegistries.ITEM.getKey(item.getItem()));
    }
}
