package org.openysm.showcase.publication.client;

import org.openysm.showcase.publication.LookProtocol.Appearance;
import org.openysm.showcase.publication.LookProtocol.Inspection;

import java.util.UUID;

/** One operator's selected preview. This state never becomes a world appearance reference. */
final class ShowcaseInspection {
    final long id;
    final UUID target;
    private Inspection response;
    private String transferStatus = "";

    ShowcaseInspection(long id, UUID target) {
        this.id = id;
        this.target = target;
    }

    void accept(Inspection incoming) {
        Appearance look = incoming.look();
        if (incoming.requestId() != id || look != null && !target.equals(look.player())) return;
        Appearance previous = look();
        if (look != null && previous != null && look.revision() < previous.revision()) return;
        if (look == null || previous == null || look.revision() != previous.revision()) transferStatus = "";
        response = incoming;
    }

    Inspection response() { return response; }
    Appearance look() { return response == null ? null : response.look(); }
    String transferStatus() { return transferStatus; }
    void transferStatus(String value) { transferStatus = value; }
}
