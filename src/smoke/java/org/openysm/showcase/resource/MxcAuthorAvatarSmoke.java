package org.openysm.showcase.resource;

import org.openysm.showcase.client.gui.metadata.ModelDisplayAssets;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawImage;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawMetadata.Author;

import java.util.Map;

/** Checks MXC avatar positions and legacy lookup without starting Minecraft. */
public final class MxcAuthorAvatarSmoke {
    private MxcAuthorAvatarSmoke() {}

    public static void checkFixture(RawYsmModel imported, RawYsmModel cached) throws Exception {
        var first = imported.metadata.authors.get(0);
        var second = imported.metadata.authors.get(1);
        check(imported.metadata.authors.size() == 2 && first.name.equals(second.name), "two duplicate names");
        check(first.avatarImage == null && second.avatarImage != null, "source avatar position");
        checkDisplayedAvatar(imported);

        check(cached.formatVersion == 32, "format 32");
        checkAuthorFields(first, cached.metadata.authors.get(0));
        checkAuthorFields(second, cached.metadata.authors.get(1));
        checkDisplayedAvatar(cached);

        verifyLegacyLookup();
        System.out.println("MXC duplicate-name sparse avatar and legacy avatar lookup passed");
    }

    private static void checkDisplayedAvatar(RawYsmModel model) {
        var assets = displayAssets(model);
        check(assets.getAuthorAvatar(0) == null && assets.getAuthorAvatar(1) != null, "details select by creator position");
    }

    private static void verifyLegacyLookup() throws Exception {
        var source = new RawYsmModel();
        source.formatVersion = 65535;
        var first = new Author();
        first.name = "No Avatar";
        var second = new Author();
        second.name = "Source Avatar";
        second.avatar = "avatars/source.png";
        second.avatarImage = new RawImage();
        second.avatarImage.name = second.name;
        second.avatarImage.data = new byte[] {0, 0, 0, (byte) 255};
        second.avatarImage.format = -1;
        second.avatarImage.width = 1;
        second.avatarImage.height = 1;
        second.avatarImage.unknownFlag = 1;
        source.metadata.authors.add(first);
        source.metadata.authors.add(second);
        checkDisplayedAvatar(source);

        var cached = roundTrip(source);
        check(cached.metadata.authors.get(0).avatarImage != null && cached.metadata.authors.get(1).avatarImage == null,
                "existing cache avatars keep ordinal assignment");
        checkDisplayedAvatar(cached);
    }

    private static ModelDisplayAssets displayAssets(RawYsmModel model) {
        return new ModelDisplayAssets("", false, YSMClientMapper.buildAvatarTextures(model.metadata, model.formatVersion), Map.of());
    }

    private static RawYsmModel roundTrip(RawYsmModel model) throws Exception {
        try (var body = YSMBinarySerializer.serialize(model, 32, true);
             var reader = new YSMBinaryDeserializer(body.toArray(), 32)) {
            return reader.deserializeKeepOpen();
        }
    }

    private static void checkAuthorFields(Author source, Author cached) {
        check(source.name.equals(cached.name) && source.role.equals(cached.role) && source.comment.equals(cached.comment)
                && source.contacts.equals(cached.contacts), "name, role, comment, and contact fields survive");
    }

    private static void check(boolean passed, String label) {
        if (!passed) throw new AssertionError(label);
    }
}
