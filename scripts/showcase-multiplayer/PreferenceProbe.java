package org.openysm.showcase.publication.client;

import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.client.ShowcasePreferences.Choice;
import org.openysm.showcase.publication.client.ShowcasePreferences.Preference;

import java.nio.file.Path;
import java.util.UUID;

/** Cross the real preference storage boundary in separate publisher and reader JVMs without running a game. */
public final class PreferenceProbe {
    public static void main(String[] args) {
        boolean write = args[0].equals("save");
        Path directory = Path.of(args[1]);
        String endpoint = args[2] + "|play.example.invalid:25565";
        UUID account = UUID.fromString(args[3]);
        UUID player = UUID.fromString(args[4]);
        Preference[] cases = {
                new Preference(Mode.PUBLIC, new Choice(args[5], "skin", args[6], "original-client-fingerprint")),
                new Preference(Mode.PUBLIC, new Choice("catalog-shared", "surface", "", null)),
                new Preference(Mode.VANILLA, null),
                new Preference(Mode.LOCAL, new Choice("服内目录/已选", "夏夜", "", null))
        };
        for (int i = 0; i < cases.length; i++) {
            UUID id = new UUID(player.getMostSignificantBits(), player.getLeastSignificantBits() + i);
            var preferences = new ShowcasePreferences(directory, endpoint, account, id);
            if (write) preferences.write(cases[i]);
            if (!cases[i].equals(preferences.read())) throw new AssertionError("Lost preference " + i);
        }
        if (new ShowcasePreferences(directory, endpoint, UUID.randomUUID(), player).read() != null
                || new ShowcasePreferences(directory, endpoint, account, UUID.randomUUID()).read() != null
                || new ShowcasePreferences(directory, endpoint.replace("play.", "other."), account, player).read() != null
                || new ShowcasePreferences(directory, UUID.randomUUID() + "|play.example.invalid:25565", account, player).read() != null) {
            throw new AssertionError("Preference escaped its endpoint, world, account or UUID");
        }
    }
}
