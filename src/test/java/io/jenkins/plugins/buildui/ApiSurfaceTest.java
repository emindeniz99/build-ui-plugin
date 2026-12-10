package io.jenkins.plugins.buildui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.Beta;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/**
 * Jenkins needs many classes public (extensions, actions, views), and each
 * public class another plugin compiles against is a promise. The promise is
 * the table in docs/design.md section 19; everything else must say it is
 * internal, so another plugin's build fails instead of ours breaking it later.
 * Until 1.0 the promise is beta: the API types say so, and another plugin's
 * build must opt in, so its author has read that a 0.x release may change them.
 */
class ApiSurfaceTest {

    /** The public API: docs/design.md section 19. {@code FormFrom} only holds the two nested types. */
    private static final Set<String> API = Set.of(
            "io.jenkins.plugins.buildui.DataProvider",
            "io.jenkins.plugins.buildui.FormFrom",
            "io.jenkins.plugins.buildui.FormFrom$Reader",
            "io.jenkins.plugins.buildui.FormFrom$Files");

    @Test
    void everyPublicTypeIsEitherInTheApiTableOrMarkedInternal() throws Exception {
        URI classes = DataProvider.class.getProtectionDomain().getCodeSource().getLocation().toURI();
        Path root = Path.of(classes);
        List<String> names;
        try (Stream<Path> files = Files.walk(root.resolve("io/jenkins/plugins/buildui"))) {
            names = files.filter(f -> f.toString().endsWith(".class"))
                    .map(f -> root.relativize(f).toString().replace('/', '.').replaceAll("\\.class$", ""))
                    .toList();
        }
        assertTrue(names.size() > 30, "found only " + names.size() + " classes under " + root);

        Set<String> unmarked = new TreeSet<>();
        Set<String> notBeta = new TreeSet<>();
        Set<String> seenApi = new TreeSet<>();
        for (String name : names) {
            Class<?> type = Class.forName(name, false, DataProvider.class.getClassLoader());
            if (!reachable(type)) {
                continue;
            }
            if (API.contains(name)) {
                seenApi.add(name);
                // FormFrom only holds the two nested types; its own members are package-private.
                if (type != FormFrom.class && !marked(type, Beta.class)) {
                    notBeta.add(name);
                }
            } else if (!marked(type, NoExternalUse.class)) {
                unmarked.add(name);
            }
        }
        assertEquals(Set.of(), unmarked, "add @Restricted(NoExternalUse.class), or add the type to design.md section 19 and to this test");
        assertEquals(new TreeSet<>(API), seenApi, "an API type is gone or no longer public; that breaks other plugins");
        assertEquals(Set.of(), notBeta, "until 1.0 an API type carries @Restricted(Beta.class); without it a plugin compiles against"
                + " an API that may still change, and nothing told its author");
    }

    @Test
    void theGuideSaysWhatBetaAsksOfAnotherPluginsBuild() throws Exception {
        // Without the property the other plugin's build fails at the access-modifier check, and the
        // message names the class and not the fix. The guide is where its author looks.
        String guide = Files.readString(Path.of("docs/extending.md"));
        assertTrue(guide.contains("<useBeta>true</useBeta>"), "docs/extending.md must show the useBeta property");
        assertTrue(guide.contains("@Restricted(Beta.class)") && guide.contains("may change"), "docs/extending.md must say what beta means");
    }

    private static boolean marked(Class<?> type, Class<?> restriction) {
        Restricted restricted = type.getAnnotation(Restricted.class);
        return restricted != null && List.of(restricted.value()).contains(restriction);
    }

    /** Public, and so is every class it nests in. */
    private static boolean reachable(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getDeclaringClass()) {
            if (!Modifier.isPublic(c.getModifiers()) || c.isAnonymousClass() || c.isLocalClass()) {
                return false;
            }
        }
        return true;
    }
}
