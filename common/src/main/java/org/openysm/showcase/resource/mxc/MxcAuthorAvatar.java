package org.openysm.showcase.resource.mxc;

/** Creator positions stored in the existing format-32 avatar image name. */
public final class MxcAuthorAvatar {
    // This internal namespace is reserved for MXC cache image names, never used as an asset path.
    private static final String PREFIX = "\0openysm:mxc:author/";

    private MxcAuthorAvatar() {}

    public static String imageName(int index) {
        return PREFIX + index;
    }

    public static int authorIndex(String name) {
        if (name == null || !name.startsWith(PREFIX)) return -1;
        try {
            int index = Integer.parseInt(name, PREFIX.length(), name.length(), 10);
            return index >= 0 && name.equals(imageName(index)) ? index : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }
}
