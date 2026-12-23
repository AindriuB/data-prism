package io.github.aindriub.dataprism.orchestration.catalog;

import io.github.aindriub.dataprism.core.model.StrictYaml;
import io.github.aindriub.dataprism.core.refusal.StartupRefusalException;
import java.util.regex.Pattern;

/** The source-name grammar {@code [a-z][a-z0-9-]{0,63}}. A name outside it refuses startup. */
final class SourceNames {

    private static final Pattern GRAMMAR = Pattern.compile("[a-z][a-z0-9-]{0,63}");

    private SourceNames() {
    }

    static void require(String name) {
        if (!GRAMMAR.matcher(name).matches()) {
            String shown = StrictYaml.shown(name);
            // A long name is shown cut, so the message has to state the cap.
            throw new StartupRefusalException("INVALID_SOURCE_NAME", shown, "source " + shown
                    + " is not a usable name: lower-case letters, digits and - only, starting with a letter,"
                    + " at most 64 characters");
        }
    }
}
