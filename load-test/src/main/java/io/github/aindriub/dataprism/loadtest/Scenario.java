package io.github.aindriub.dataprism.loadtest;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One load-test scenario, read from a JSON file in {@code scenarios/}.
 *
 * <p>The format is the contract for the later 500-source and soak scenarios too: {@code load} takes either a
 * fixed {@code calls} count, a {@code durationSeconds}, or both (whichever is reached first), and a
 * {@code ratePerSecond} of zero means "as fast as the workers can go".
 *
 * @param name          the scenario's name; it is the result file's prefix and matches the scenario file's name
 * @param sources       how many synthetic sources to generate and configure
 * @param sourceLatency the per-source response latency distribution, uniform over the stated band
 * @param load          how the driver calls {@code get_entity_context}
 * @param limits        the {@code dataprism.limits.*} the server is started with; omitted keys take the
 *                      framework default, except {@code max-sources}, which takes {@code sources}
 * @param seed          seeds the sources' latency sampling, so a run's source behaviour is reproducible
 * @param slowSources   how many of the {@code sources} (the last ones) answer within {@code slowLatency} instead
 *                      of {@code sourceLatency}; 0 means none. Lets a scenario time out some sources and not all
 *                      (a call in which every source fails is refused, and reports no per-source statuses)
 * @param slowLatency   the band the slow sources answer within; required when {@code slowSources} is above 0
 * @param mix           the weights of the calls the driver makes; absent means {@code get_entity_context} only,
 *                      each call on a fresh or pooled subject. Present, the scenario also drives {@code list_sources},
 *                      {@code describe_source}, {@code follow} and invalid links
 * @param target        an already-running endpoint to drive instead of starting the synthetic sources and a server;
 *                      absent means the harness starts its own
 */
public record Scenario(String name, int sources, Latency sourceLatency, Load load, Limits limits, long seed,
                       int slowSources, Latency slowLatency, Mix mix, Target target) {

    /** A scenario with no call mix and no external target: the original shape. */
    public Scenario(String name, int sources, Latency sourceLatency, Load load, Limits limits, long seed,
                    int slowSources, Latency slowLatency) {
        this(name, sources, sourceLatency, load, limits, seed, slowSources, slowLatency, null, null);
    }

    /**
     * Relative weights of the calls one worker makes. A weight of 0 (or an absent field) means never. The
     * names are the closed set of what the driver can issue; an unknown name is rejected when the scenario loads.
     *
     * @param entityContext         {@code get_entity_context} naming no sources
     * @param targetedEntityContext {@code get_entity_context} naming sources taken from the last {@code list_sources}
     * @param listSources           {@code list_sources}, continuing the worker's walk through its pages
     * @param describeSource        {@code describe_source} of a label from the last {@code list_sources}
     * @param follow                {@code follow} of a link from the last result's {@code _links}
     * @param invalidLink           {@code follow} of a held link whose ciphertext was altered, so the server must refuse it
     * @param followTranslated      {@code follow} of a held translated link (one carrying a {@code toNamespace})
     */
    public record Mix(int entityContext, int targetedEntityContext, int listSources, int describeSource,
                      int follow, int invalidLink, int followTranslated) {

        /** A mix with no translated follows. */
        public Mix(int entityContext, int targetedEntityContext, int listSources, int describeSource,
                   int follow, int invalidLink) {
            this(entityContext, targetedEntityContext, listSources, describeSource, follow, invalidLink, 0);
        }

        public Mix {
            for (var weight : Map.of("entityContext", entityContext, "targetedEntityContext", targetedEntityContext,
                    "listSources", listSources, "describeSource", describeSource, "follow", follow,
                    "invalidLink", invalidLink, "followTranslated", followTranslated).entrySet()) {
                if (weight.getValue() < 0) {
                    throw new IllegalArgumentException("scenario mix." + weight.getKey() + " must not be negative");
                }
            }
            if (total(entityContext, targetedEntityContext, listSources, describeSource, follow, invalidLink,
                    followTranslated) <= 0) {
                throw new IllegalArgumentException("scenario mix needs at least one weight above 0");
            }
        }

        /** Whether the server needs a key resolver for this mix. */
        boolean needsResolver() {
            return followTranslated > 0;
        }

        int total() {
            return total(entityContext, targetedEntityContext, listSources, describeSource, follow, invalidLink,
                    followTranslated);
        }

        /** Whether the server must have links enabled for this mix. */
        boolean needsLinks() {
            return follow > 0 || invalidLink > 0 || followTranslated > 0;
        }

        private static int total(int... weights) {
            int sum = 0;
            for (int weight : weights) {
                sum += Math.max(weight, 0);
            }
            return sum;
        }
    }

    /**
     * An endpoint that is already running, such as the load balancer of the three-member overlay.
     *
     * @param baseUrl    the server's base URL; the MCP endpoint is {@code /mcp} under it
     * @param tokenUrl   the token issuer's {@code POST /token} URL; a token lives {@code tokenLifetimeMinutes}
     *                   and is replaced before it ends. An issuer whose certificate the JVM does not trust needs
     *                   the usual {@code javax.net.ssl.trustStore} properties
     * @param entityType the entity type asked for; default {@code PARCEL}
     * @param subjects   the subject ids called, cycled; absent means generated ids as for a started server
     * @param tokenLifetimeMinutes how long a minted token lives; default 60
     * @param scopeLifetimeHours   how long a privacy scope lives on the target; default 8
     * @param scopeReadBudget      the per-subject read budget the target applies; absent means unknown, and the
     *                             result then judges no refusal against it
     * @param scopeTotalReadBudget the target's read total of one scope; default 50000, the framework's
     */
    public record Target(String baseUrl, String tokenUrl, String entityType, java.util.List<String> subjects,
                         int tokenLifetimeMinutes, int scopeLifetimeHours, Integer scopeReadBudget,
                         Integer scopeTotalReadBudget) {

        /** A target whose read budgets the scenario does not state. */
        public Target(String baseUrl, String tokenUrl, String entityType, java.util.List<String> subjects,
                      int tokenLifetimeMinutes, int scopeLifetimeHours) {
            this(baseUrl, tokenUrl, entityType, subjects, tokenLifetimeMinutes, scopeLifetimeHours, null, null);
        }

        public Target {
            if (baseUrl == null || !baseUrl.matches("https?://[^\\s/]+")) {
                throw new IllegalArgumentException("scenario target.baseUrl must be an http or https origin");
            }
            if (tokenUrl == null || !tokenUrl.matches("https?://\\S+")) {
                throw new IllegalArgumentException("scenario target.tokenUrl must be an http or https URL");
            }
            entityType = entityType == null || entityType.isBlank() ? SourceGenerator.ENTITY_TYPE : entityType;
            subjects = subjects == null ? java.util.List.of() : java.util.List.copyOf(subjects);
            tokenLifetimeMinutes = tokenLifetimeMinutes <= 0 ? 60 : tokenLifetimeMinutes;
            scopeLifetimeHours = scopeLifetimeHours <= 0 ? 8 : scopeLifetimeHours;
            scopeTotalReadBudget = scopeTotalReadBudget == null
                    ? Integer.valueOf(Limits.DEFAULT_SCOPE_TOTAL_READ_BUDGET) : scopeTotalReadBudget;
        }
    }

    /** Uniform latency band, in milliseconds, each source responds within. */
    public record Latency(int minMs, int maxMs) { }

    /**
     * @param concurrency    simultaneous callers, each with its own MCP session
     * @param calls          measured calls to make; 0 means run for {@code durationSeconds}
     * @param warmupCalls    calls made first and not measured
     * @param ratePerSecond  target start rate across all callers; 0 means unpaced
     * @param durationSeconds measured run length; 0 means run for {@code calls}
     * @param callTimeoutSeconds how long the client waits for one call before counting a transport failure
     * @param subjectPool    0 asks for a different subject on every call; above 0 the calls cycle through that many
     *                       subjects, so the per-subject read budget is reached
     * @param intervalSeconds how often the driver writes an interval row; 0 or absent means one hour
     */
    public record Load(int concurrency, int calls, int warmupCalls, int ratePerSecond, int durationSeconds,
                       int callTimeoutSeconds, int subjectPool, int intervalSeconds) {

        /** The interval rows' default spacing. */
        public static final int DEFAULT_INTERVAL_SECONDS = 3600;

        /** A load with the default interval. */
        public Load(int concurrency, int calls, int warmupCalls, int ratePerSecond, int durationSeconds,
                    int callTimeoutSeconds, int subjectPool) {
            this(concurrency, calls, warmupCalls, ratePerSecond, durationSeconds, callTimeoutSeconds, subjectPool, 0);
        }

        public Load {
            intervalSeconds = intervalSeconds <= 0 ? DEFAULT_INTERVAL_SECONDS : intervalSeconds;
            callTimeoutSeconds = callTimeoutSeconds <= 0 ? 30 : callTimeoutSeconds;
            if (callTimeoutSeconds < LoadDriver.CONNECT_TIMEOUT.toSeconds()) {
                // Below the connect timeout a connect timeout could never be told from a read timeout.
                throw new IllegalArgumentException("scenario load.callTimeoutSeconds must be at least the "
                        + LoadDriver.CONNECT_TIMEOUT.toSeconds() + " s connect timeout");
            }
        }
    }

    /**
     * The seven {@code dataprism.limits.*} keys. Every field except {@code maxSources} is explicit once built;
     * {@code maxSources} stays null until the enclosing {@link Scenario} resolves it to the source count.
     */
    public record Limits(Integer maxSources, Integer maxRecords, String maxResponseSize, String perSourceTimeout,
                         Integer maxConcurrency, Integer scopeReadBudget, Integer scopeTotalReadBudget) {

        static final int DEFAULT_SCOPE_TOTAL_READ_BUDGET = 50_000;

        /** Limits with the framework's scope read total. */
        public Limits(Integer maxSources, Integer maxRecords, String maxResponseSize, String perSourceTimeout,
                      Integer maxConcurrency, Integer scopeReadBudget) {
            this(maxSources, maxRecords, maxResponseSize, perSourceTimeout, maxConcurrency, scopeReadBudget, null);
        }

        public Limits {
            // The framework defaults, docs/configuration.md "dataprism.limits". Stated explicitly so the
            // result file always records every effective value rather than "whatever the server defaulted".
            maxRecords = maxRecords == null ? Integer.valueOf(500) : maxRecords;
            maxResponseSize = maxResponseSize == null ? "512KB" : maxResponseSize;
            perSourceTimeout = perSourceTimeout == null ? "3s" : perSourceTimeout;
            maxConcurrency = maxConcurrency == null ? Integer.valueOf(4) : maxConcurrency;
            scopeReadBudget = scopeReadBudget == null ? Integer.valueOf(100) : scopeReadBudget;
            scopeTotalReadBudget = scopeTotalReadBudget == null
                    ? Integer.valueOf(DEFAULT_SCOPE_TOTAL_READ_BUDGET) : scopeTotalReadBudget;
        }

        /** Framework defaults, with {@code max-sources} large enough to call every generated source. */
        public static Limits defaults(int sources) {
            return new Limits(sources, null, null, null, null, null);
        }

        /** The server properties these limits become, in {@code dataprism.limits.*} form. */
        public Map<String, String> asProperties() {
            Map<String, String> properties = new LinkedHashMap<>();
            properties.put("dataprism.limits.max-sources", String.valueOf(maxSources));
            properties.put("dataprism.limits.max-records", String.valueOf(maxRecords));
            properties.put("dataprism.limits.max-response-size", maxResponseSize);
            properties.put("dataprism.limits.per-source-timeout", perSourceTimeout);
            properties.put("dataprism.limits.max-concurrency", String.valueOf(maxConcurrency));
            properties.put("dataprism.limits.scope-read-budget", String.valueOf(scopeReadBudget));
            properties.put("dataprism.limits.scope-total-read-budget", String.valueOf(scopeTotalReadBudget));
            return properties;
        }
    }

    /** The longest run: past it the credential rotation has not been shown to hold. */
    public static final int MAX_DURATION_SECONDS = 24 * 60 * 60;

    private static final java.util.regex.Pattern SAFE_NAME = java.util.regex.Pattern.compile("[a-z0-9][a-z0-9-]*");

    public Scenario {
        if (name == null || !SAFE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "scenario name must be lower-case letters, digits and hyphens (it names the result file): " + name);
        }
        if (target != null) {
            // A target serves its own sources and applies its own limits: a scenario field the harness cannot
            // apply would be reported as if it had been (a false result).
            String set = sources != 0 ? "sources" : slowSources != 0 ? "slowSources"
                    : slowLatency != null ? "slowLatency" : limits != null ? "limits" : null;
            if (set != null) {
                throw new IllegalArgumentException("scenario " + set + " cannot be set with a target:"
                        + " the target serves its own sources and sets its own limits");
            }
        } else if (sources <= 0) {
            throw new IllegalArgumentException("scenario needs at least one source");
        }
        if (sourceLatency == null) {
            sourceLatency = new Latency(5, 25);
        }
        if (slowSources < 0 || slowSources > sources) {
            throw new IllegalArgumentException("scenario slowSources must be between 0 and sources");
        }
        if (slowSources > 0 && slowLatency == null) {
            throw new IllegalArgumentException("scenario slowSources needs a slowLatency band");
        }
        if (load == null || load.concurrency() <= 0) {
            throw new IllegalArgumentException("scenario load needs a concurrency of at least 1");
        }
        for (var field : Map.of("calls", load.calls(), "warmupCalls", load.warmupCalls(),
                "ratePerSecond", load.ratePerSecond(), "durationSeconds", load.durationSeconds(),
                "subjectPool", load.subjectPool()).entrySet()) {
            if (field.getValue() < 0) {
                throw new IllegalArgumentException("scenario load." + field.getKey() + " must not be negative");
            }
        }
        if (load.durationSeconds() > MAX_DURATION_SECONDS) {
            throw new IllegalArgumentException("scenario load.durationSeconds must not exceed 24 hours ("
                    + MAX_DURATION_SECONDS + " s)");
        }
        if (load.calls() <= 0 && load.durationSeconds() <= 0) {
            throw new IllegalArgumentException("scenario load needs calls or durationSeconds");
        }
        if (target != null) {
            limits = null;
        } else if (limits == null) {
            limits = Limits.defaults(sources);
        } else if (limits.maxSources() == null) {
            // Unstated means "call every source": a scenario of N sources that can call only the
            // framework's default 8 would silently measure a skipped fan-out. A scenario that wants
            // that states max-sources itself.
            limits = new Limits(sources, limits.maxRecords(), limits.maxResponseSize(), limits.perSourceTimeout(),
                    limits.maxConcurrency(), limits.scopeReadBudget(), limits.scopeTotalReadBudget());
        }
    }

    public static Scenario load(Path file) throws IOException {
        JsonMapper mapper = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
        try {
            Scenario scenario = mapper.readValue(Files.readString(file), Scenario.class);
            String expected = file.getFileName().toString().replaceFirst("\\.json$", "");
            if (!scenario.name().equals(expected)) {
                throw new IllegalArgumentException("scenario name \"" + scenario.name()
                        + "\" must match its file name " + file.getFileName());
            }
            return scenario;
        } catch (tools.jackson.databind.exc.ValueInstantiationException invalid) {
            // The record's own validation, wrapped by the mapper: surface it as what it is.
            if (invalid.getCause() instanceof IllegalArgumentException cause) {
                throw cause;
            }
            throw invalid;
        }
    }
}
