package org.openysm.showcase.client.entity;

import net.minecraft.world.entity.Entity;

import java.util.concurrent.atomic.AtomicInteger;

/** 26.2 only assigns IDs to world entities. GUI-only entities never join a level. */
public final class PreviewEntityIds {
    private static final AtomicInteger NEXT = new AtomicInteger(-1);

    private PreviewEntityIds() {}

    public static <T extends Entity> T assign(T preview) {
        if (preview != null) preview.setId(NEXT.getAndDecrement());
        return preview;
    }
}
