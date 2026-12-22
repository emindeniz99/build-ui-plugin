package io.jenkins.plugins.buildui;

import com.fasterxml.jackson.databind.JsonNode;
import hudson.Util;
import hudson.util.FormValidation;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * What the Test button of a data source and of an ArgoCD server shows: the
 * answer a form would get, or why there is none. Only an administrator sees
 * it, so a failure also names its causes, cleaned as for the log.
 */
final class TestButton {

    static final int MAX_CHARS = 2000;
    static final int MAX_LINES = 20;

    /** The status an upstream answered with, and what is left of its answer for a form. */
    record Got(int status, JsonNode answer) {}

    private TestButton() {}

    /** @param prepare checks the settings, and gives the call to time */
    static FormValidation check(Supplier<Supplier<Got>> prepare) {
        try {
            Supplier<Got> call = prepare.get();
            long start = System.nanoTime();
            Got got = call.get();
            return answered(got, (System.nanoTime() - start) / 1_000_000);
        } catch (IllegalArgumentException e) {
            String message = String.valueOf(e.getMessage());
            return FormValidation.error(message.substring(0, 1).toUpperCase(Locale.ROOT) + message.substring(1) + SharedCalls.causes(e));
        }
    }

    /** A list goes one entry per line: 120 entries spread over four lines each pushed the page's other settings away. */
    private static FormValidation answered(Got got, long millis) {
        JsonNode answer = got.answer();
        List<String> lines = new ArrayList<>();
        if (answer.isArray()) {
            answer.forEach(entry -> lines.add(entry.toString()));
        } else {
            lines.addAll(List.of(answer.toPrettyString().split("\\R")));
        }
        String all = String.join("\n", lines.subList(0, Math.min(lines.size(), MAX_LINES)));
        boolean cut = lines.size() > MAX_LINES || all.length() > MAX_CHARS;
        return FormValidation.okWithMarkup("It answered HTTP " + got.status() + " in " + millis + " ms. A form gets "
                + (answer.isArray() ? "a list of " + answer.size() + (answer.size() == 1 ? " entry, " : " entries, ") : "")
                + String.format(Locale.ROOT, "%,d", answer.toString().length()) + " characters of JSON"
                + (cut ? ". It starts with:" : ":")
                + "<pre>" + Util.xmlEscape(all.substring(0, Math.min(all.length(), MAX_CHARS))) + "</pre>");
    }
}
