package org.openysm.showcase.model.format;

import java.util.Map;

/** Immutable-by-convention directory pack metadata shared with the local picker UI. */
public final class ServerPackInfo {
    public String folderPath;
    public byte[] iconData;
    public int iconWidth, iconHeight, iconFormat;
    public String name;
    public String description;
    public Map<String, Map<String, String>> lang;
}
