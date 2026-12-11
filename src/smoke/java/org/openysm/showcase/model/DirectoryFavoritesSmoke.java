package org.openysm.showcase.model;

import org.openysm.showcase.capability.StarModelsCapability;

public final class DirectoryFavoritesSmoke {
    public static void main(String[] args) {
        var stars = new StarModelsCapability();
        String exact = "界".repeat(341) + "x";
        String historical = "界".repeat(342);
        require(stars.tryAddFavorite(exact), "Exactly 1024 UTF-8 bytes are accepted");
        require(!stars.tryAddFavorite(exact) && !stars.tryAddFavorite(historical) && !stars.tryAddFavorite(""),
                "Duplicate, blank and overlong additions do not change the set");
        for (int i = 0; i < 511; i++) {
            require(stars.tryAddFavorite("local/model-" + i), "Normal local keys fit within capacity");
        }
        require(!stars.tryAddFavorite("new"), "The 513th new favorite is refused");
        stars.addModel(historical); // The same unrestricted import path as the CCA reader.
        require(stars.getStarModels().size() == 513 && stars.containsModel(historical),
                "Legacy records over the count and key limits survive import");
        stars.removeModel(historical);
        require(!stars.containsModel(historical) && !stars.tryAddFavorite("new"), "Legacy keys remain removable");
        stars.removeModel(exact);
        require(stars.tryAddFavorite("new") && stars.getStarModels().size() == 512, "Removing a favorite frees a slot");
        System.out.println("Directory favorites passed: UTF-8 limits, bounded adds, legacy retention and removal");
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
