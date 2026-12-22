package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jenkinsci.plugins.structs.describable.DescribableModel;
import org.jenkinsci.plugins.structs.describable.DescribableParameter;
import org.junit.jupiter.api.Test;

/**
 * The job configuration page and Pipeline Syntax show a help file for each
 * field that has one. Every field of {@code uiParameter} and {@code uiPanel}
 * has one, and each ends with a link to its section of docs/reference.md
 * that finds a heading there.
 */
class HelpFilesTest {

    private static final String REFERENCE = "https://github.com/emindeniz99/build-ui-plugin/blob/main/docs/reference.md#";
    private static final Pattern LINK = Pattern.compile("<a href=\"" + Pattern.quote(REFERENCE) + "([^\"]+)\">[^<]+</a> in the form reference\\.</p>\\s*</div>\\s*$");

    @Test
    void everyFieldOfTheParametersConfigPageHasHelpThatLinksToTheReference() throws IOException {
        String jelly = resource(UiParameterDefinition.class, "config.jelly");
        List<String> fields = new ArrayList<>();
        Matcher m = Pattern.compile("field=\"([^\"]+)\"").matcher(jelly);
        while (m.find()) {
            fields.add(m.group(1));
        }
        assertEquals(List.of("name", "description", "runtime", "formFrom", "module", "html", "css", "sandbox", "schema", "defaultJson", "repositories"), fields);
        for (String field : fields) {
            checkHelp(UiParameterDefinition.class, "help-" + field + ".html");
        }
    }

    @Test
    void everyArgumentOfUiPanelHasHelpThatLinksToTheReference() throws IOException {
        // uiPanel has no configuration page of its own; Pipeline Syntax shows these next to each argument.
        checkHelp(UiPanelStep.class, "help.html");
        List<String> arguments = new ArrayList<>();
        for (DescribableParameter p : new DescribableModel<>(UiPanelStep.class).getParameters()) {
            arguments.add(p.getName());
        }
        assertEquals(Set.of("title", "runtime", "module", "html", "css", "data", "sandbox"), new HashSet<>(arguments));
        for (String argument : arguments) {
            checkHelp(UiPanelStep.class, "help-" + argument + ".html");
        }
    }

    private static void checkHelp(Class<?> owner, String name) throws IOException {
        String help = resource(owner, name);
        assertTrue(help.startsWith("<div>"), owner.getSimpleName() + "/" + name);
        Matcher link = LINK.matcher(help);
        assertTrue(link.find(), owner.getSimpleName() + "/" + name + " ends with a link to docs/reference.md: " + help);
        assertTrue(anchors().contains(link.group(1)), "docs/reference.md has no heading for #" + link.group(1) + " (" + name + ")");
        assertFalse(help.contains("example.org") || help.contains("http://"), help);
    }

    private static String resource(Class<?> owner, String name) throws IOException {
        try (InputStream in = owner.getResourceAsStream(owner.getSimpleName() + "/" + name)) {
            assertNotNull(in, owner.getSimpleName() + "/" + name + " is missing");
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Set<String> anchors;

    /**
     * GitHub's anchor for each heading of docs/reference.md, as js/test/check.test.mjs computes it: the
     * heading's text in lower case without punctuation, a hyphen for each space, and -1, -2 ... after a
     * repeated one. Headings inside code blocks do not count.
     */
    static synchronized Set<String> anchors() throws IOException {
        if (anchors == null) {
            String markdown = Files.readString(Path.of(System.getProperty("basedir", "."), "docs", "reference.md"))
                    .replaceAll("(?ms)^```.*?^```$", "");
            Map<String, Integer> seen = new HashMap<>();
            Set<String> out = new HashSet<>();
            Matcher h = Pattern.compile("(?m)^#{1,6} (.+)$").matcher(markdown);
            while (h.find()) {
                String slug = h.group(1).replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1").toLowerCase(Locale.ROOT)
                        .replaceAll("[^\\p{L}\\p{N}\\s_-]", "").replaceAll("\\s", "-");
                int n = seen.merge(slug, 1, Integer::sum) - 1;
                out.add(n == 0 ? slug : slug + "-" + n);
            }
            anchors = out;
        }
        return anchors;
    }

    @Test
    void theAnchorsAreGitHubs() throws IOException {
        // A slug the test computes wrongly would let a broken link pass; these headings are known on GitHub.
        assertTrue(anchors().containsAll(Set.of("uiparameter-fields", "forms-in-the-repository-formfrom", "sandboxed-forms-optional",
                "panels-on-the-build-page", "one-html-text-for-the-whole-form")), anchors().toString());
        assertFalse(anchors().contains("uiParameter-fields"));
    }
}
