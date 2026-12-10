package org.openysm.showcase.model;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Read-only filter rules for packaged picker models; each package owns its own file. */
public final class BundledModelVisibility {
    private final List<Pattern> rules;

    private BundledModelVisibility(List<Pattern> rules) { this.rules = List.copyOf(rules); }

    public static BundledModelVisibility load(Path file) {
        List<Pattern> rules = new ArrayList<>();
        try (var reader = new BufferedReader(new InputStreamReader(
                Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try { rules.add(Pattern.compile(line)); }
                catch (PatternSyntaxException ignored) { }
            }
        } catch (IOException ignored) { }
        return new BundledModelVisibility(rules);
    }

    public boolean hides(String id) {
        if (!BundledModels.contains(id)) return false;
        String resource = "assets/openysm_showcase/builtin/" + BundledModels.path(id) + "/";
        return rules.stream().anyMatch(rule -> rule.matcher(resource).find());
    }
}
