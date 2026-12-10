package org.openysm.showcase.resource.mxc;

import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.ConfigForm;
import org.openysm.showcase.resource.pojo.RawYsmModel.ExtraAnimationButton;
import org.openysm.showcase.resource.pojo.RawYsmModel.ExtraAnimationClassify;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawLanguageFile;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawMetadata;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

import static org.openysm.showcase.resource.mxc.MxcModelImporter.put;
import static org.openysm.showcase.resource.mxc.MxcModelImporter.requiredName;

/** Authored labels, model configuration and attribution from the MXC manifest. */
final class MxcPresentation {
    private static final Pattern ASSIGNABLE_FORM_VALUE = Pattern.compile("(?i)(?:v|variable)(?:\\.[a-z_][a-z0-9_]*)+");
    private static final long MAX_EXPORT_TIMESTAMP = 253_402_300_799L;

    private MxcPresentation() {}

    static void read(RawYsmModel model, MxcProto info, MxcMedia media, MxcPrograms programs) throws IOException {
        metadata(model.metadata, info.message(4), media);
        for (MxcProto language : info.messages(1, 64)) {
            String locale = requiredName(language, 1, "locale");
            var translations = new LinkedHashMap<String, String>();
            readPairs(language, 2, 4096, translations);
            put(model.languageFiles, locale, new RawLanguageFile("", translations), "language");
        }
        MxcProto export = info.message(5);
        if (export != null) {
            long timestamp = export.longInteger(1, 0);
            if (timestamp < 0 || timestamp > MAX_EXPORT_TIMESTAMP) throw new IOException("Invalid MXC export timestamp");
            // Keep the export fields in the local body without assigning a legacy source version.
            model.footer.version = 0;
            model.footer.time = timestamp;
            model.footer.extra = export.text(2, "", 8192);
        }
        settings(model, info.requiredMessage(3), media, programs);
        media.verifyPreview("thumb-button", info.integer(6, 0));
        media.verifyPreview("thumb-icon", info.integer(7, 0));
    }

    private static void metadata(RawMetadata result, MxcProto metadata, MxcMedia media) throws IOException {
        if (metadata == null) return;
        result.name = metadata.text(1, "", 8192);
        result.tips = metadata.text(2, "", 8192);
        MxcProto license = metadata.message(3);
        if (license != null) {
            result.licenseType = license.text(1, "", 256);
            result.licenseDescription = license.text(2, "", 8192);
        }
        for (MxcProto entry : metadata.messages(4, 64)) {
            var author = new RawMetadata.Author();
            author.name = entry.text(1, "", 1024);
            author.role = entry.text(2, "", 1024);
            author.comment = entry.text(4, "", 8192);
            readPairs(entry, 3, 128, author.contacts);
            MxcProto avatar = entry.message(5);
            if (avatar != null) {
                author.avatar = MxcAuthorAvatar.imageName(result.authors.size());
                author.avatarImage = media.presentation(avatar, author.avatar);
            }
            result.authors.add(author);
        }
        readPairs(metadata, 5, 128, result.links);
    }

    private static void settings(RawYsmModel model, MxcProto settings, MxcMedia media, MxcPrograms programs) throws IOException {
        var properties = model.properties;
        readPairs(settings, 1, 256, properties.extraAnimations);
        properties.defaultTexture = settings.text(4, "", 256);
        properties.previewAnimation = settings.text(5, "", 256);
        properties.disablePreviewRotation = settings.flag(6, false);
        MxcProto foreground = settings.message(7);
        if (foreground != null) {
            properties.guiForeground = "gui_foreground";
            properties.backgroundImages.add(media.presentation(foreground, properties.guiForeground));
        }
        MxcProto background = settings.message(8);
        if (background != null) {
            properties.guiBackground = "gui_background";
            properties.backgroundImages.add(media.presentation(background, properties.guiBackground));
        }

        var ids = new HashSet<String>();
        int forms = 0;
        for (MxcProto entry : settings.messages(2, 128)) {
            var button = new ExtraAnimationButton();
            button.id = requiredName(entry, 1, "form button");
            if (!ids.add(button.id)) throw new IOException("Duplicate MXC form button");
            button.name = entry.text(2, "", 1024);
            button.description = "";
            for (MxcProto form : entry.messages(4, 64)) {
                if (++forms > 2048) throw new IOException("Too many MXC form controls");
                button.forms.add(readForm(form, programs));
            }
            properties.extraAnimationButtons.add(button);
        }
        ids.clear();
        for (MxcProto entry : settings.messages(3, 64)) {
            var classification = new ExtraAnimationClassify();
            classification.id = requiredName(entry, 1, "action classification");
            if (!ids.add(classification.id)) throw new IOException("Duplicate MXC action classification");
            readPairs(entry, 2, 256, classification.extras);
            properties.extraAnimationClassifies.add(classification);
        }
    }

    private static ConfigForm readForm(MxcProto input, MxcPrograms programs) throws IOException {
        var form = new ConfigForm();
        form.type = input.text(1, "", 32);
        form.title = input.text(2, "", 8192);
        form.description = input.text(3, "", 8192);
        form.defaultValue = statement(programs.decode(input.requiredMessage(4)));
        String write = statement(programs.instruction(input.requiredMessage(9)));
        return switch (form.type) {
            case "radio" -> {
                for (MxcProto label : input.messages(8, 64)) {
                    put(form.labels, label.text(1, "", 1024), programs.instruction(label.requiredMessage(2)), "radio label");
                }
                yield form;
            }
            case "checkbox", "range" -> {
                if (!ASSIGNABLE_FORM_VALUE.matcher(form.defaultValue).matches()
                        || !write.replaceAll("\\s+", "").equalsIgnoreCase(form.defaultValue + "=t.value")) {
                    throw new IOException("Unsupported MXC form write program");
                }
                if (form.type.equals("range")) {
                    form.step = input.number(5, 1);
                    form.min = input.number(6, 0);
                    form.max = input.number(7, 0);
                    if (form.step <= 0 || form.max < form.min) throw new IOException("Invalid MXC slider range");
                }
                yield form;
            }
            default -> throw new IOException("Unsupported MXC form type");
        };
    }

    private static String statement(String source) {
        String trimmed = source.strip();
        return trimmed.endsWith(";") ? trimmed.substring(0, trimmed.length() - 1).stripTrailing() : trimmed;
    }

    private static void readPairs(MxcProto source, int index, int max, Map<String, String> entries) throws IOException {
        for (MxcProto pair : source.messages(index, max)) {
            put(entries, pair.text(1, "", 1024), pair.text(2, "", 8192), "metadata key");
        }
    }
}
