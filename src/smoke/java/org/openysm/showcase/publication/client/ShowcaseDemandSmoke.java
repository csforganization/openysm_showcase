package org.openysm.showcase.publication.client;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.openysm.showcase.publication.client.ShowcaseClientTransfers.Demand;
import org.openysm.showcase.publication.client.ShowcaseClientTransfers.Wanted;

/** A shared transfer must not collapse the set of subjects retaining its cached body. */
public final class ShowcaseDemandSmoke {
    public static void main(String[] args) {
        var demand = new Demand();
        String hash = "a".repeat(64);
        var offscreen = new Wanted(new UUID(0, 1), 1, hash, 20, 60, 1, false, 0);
        var player = new Wanted(new UUID(0, 2), 2, hash, 20, 60, 2, true, 0);
        var maid = new Wanted(new UUID(0, 3), 3, hash, 20, 60, 3, true, 0, true);
        var inspection = new Wanted(player.owner(), 2, hash, 20, 60, -1, true, 5);
        var ordinaryCooldown = Map.of(hash, 200L);
        if (ShowcaseClientTransfers.canAttempt(player, 10, 100, ordinaryCooldown, Map.of())
                || !ShowcaseClientTransfers.canAttempt(inspection, 10, 100, ordinaryCooldown, Map.of())
                || ShowcaseClientTransfers.canAttempt(inspection, 10, 0, Map.of(), ordinaryCooldown)
                || !ShowcaseClientTransfers.canAttempt(player, 10, 0, Map.of(), ordinaryCooldown)) {
            throw new AssertionError("Inspection and world backoff must be isolated in both directions");
        }
        demand.add(offscreen);
        demand.add(player);
        demand.add(maid);
        if (demand.bodies().size() != 1 || demand.bodies().get(hash) != player) {
            throw new AssertionError("Shared bytes must have only one prioritized transfer");
        }
        if (!demand.visibleSubjects().equals(List.of(player, maid))) {
            throw new AssertionError("Both visible subjects must retain shared cached bytes independently");
        }
        String successor = "b".repeat(64);
        demand.holdForReplacement(hash, successor);
        if (demand.canCutOver(hash, successor)) {
            throw new AssertionError("An unchanged visible subject still needs the shared body");
        }
        demand.clear();
        demand.add(offscreen);
        demand.holdForReplacement(hash, successor);
        if (!demand.holds(hash) || !demand.canCutOver(hash, successor) || demand.canCutOver(hash, "c".repeat(64))) {
            throw new AssertionError("An old body may only make room for its own successor, not a nearer neighbor");
        }
        demand.holdForReplacement(hash, "c".repeat(64));
        if (demand.canCutOver(hash, successor)) {
            throw new AssertionError("Another visible subject is still waiting for a different successor");
        }
        demand.clear();
        if (!demand.bodies().isEmpty() || !demand.visibleSubjects().isEmpty() || demand.holds(hash)) {
            throw new AssertionError("A new scene must not inherit stale demand");
        }
        System.out.println("Showcase shared cache demand passed: one transfer, independent ownership and protected replacement");
    }
}
