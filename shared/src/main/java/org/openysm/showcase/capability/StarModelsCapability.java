package org.openysm.showcase.capability;

import com.google.common.collect.Sets;
import org.openysm.showcase.capability.fabric.StarModelsCapabilityImpl;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.player.Player;

import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Optional;
import java.util.Set;

public class StarModelsCapability {
    private static final int MAX_FAVORITES = 512;
    private static final int MAX_KEY_BYTES = 1024;

    private Set<String> starModels = Sets.newHashSet();

    public static Optional<StarModelsCapability> get(Player player) {
        return StarModelsCapabilityImpl.get(player);
    }

    public void addModel(String str) {
        this.starModels.add(str);
    }

    /** For new UI and network writes only; saved and synced legacy entries are preserved as-is. */
    public boolean tryAddFavorite(String key) {
        if (key == null || key.isEmpty() || key.length() > MAX_KEY_BYTES || starModels.size() >= MAX_FAVORITES
                || key.getBytes(StandardCharsets.UTF_8).length > MAX_KEY_BYTES) return false;
        return starModels.add(key);
    }

    public void copyFrom(StarModelsCapability other) {
        this.starModels = other.starModels;
    }

    public void removeModel(String str) {
        this.starModels.remove(str);
    }

    public boolean containsModel(String str) {
        return this.starModels.contains(str);
    }

    public Set<String> getStarModels() {
        return this.starModels;
    }

    public void setStarModels(Set<String> set) {
        this.starModels = set;
    }

    public void clear() {
        this.starModels.clear();
    }

    public ListTag serializeNBT() {
        ListTag listTag = new ListTag();
        Iterator<String> it = this.starModels.iterator();
        while (it.hasNext()) {
            listTag.add(StringTag.valueOf(it.next()));
        }
        return listTag;
    }

    public void deserializeNBT(ListTag listTag) {
        this.starModels.clear();
        for (Tag tag : listTag) {
            tag.asString().ifPresent(this.starModels::add);
        }
    }
}