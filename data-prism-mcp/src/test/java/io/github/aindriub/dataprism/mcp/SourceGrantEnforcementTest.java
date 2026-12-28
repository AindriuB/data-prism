package io.github.aindriub.dataprism.mcp;

import io.github.aindriub.dataprism.annotations.PrivacyNamespace;
import io.github.aindriub.dataprism.audit.AuditEvent;
import io.github.aindriub.dataprism.audit.AuditRecorder;
import io.github.aindriub.dataprism.core.engine.DefaultFieldMetadataResolver;
import io.github.aindriub.dataprism.core.limits.InMemoryScopeBudget;
import io.github.aindriub.dataprism.core.limits.RequestLimits;
import io.github.aindriub.dataprism.core.link.FollowPayload;
import io.github.aindriub.dataprism.core.link.InMemoryLinkAttemptLimiter;
import io.github.aindriub.dataprism.core.link.LinkAttemptGate;
import io.github.aindriub.dataprism.core.link.LinkAttemptLimiter;
import io.github.aindriub.dataprism.core.link.LinkBinding;
import io.github.aindriub.dataprism.core.link.LinkCodec;
import io.github.aindriub.dataprism.core.link.LinkKeys;
import io.github.aindriub.dataprism.core.link.LinkRelation;
import io.github.aindriub.dataprism.core.link.LinkSettings;
import io.github.aindriub.dataprism.core.link.SealResult;
import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.core.model.Capability;
import io.github.aindriub.dataprism.core.model.PrivacyContext;
import io.github.aindriub.dataprism.core.model.PrivacyScopeType;
import io.github.aindriub.dataprism.core.model.PseudonymisationVersion;
import io.github.aindriub.dataprism.core.model.ScrubResult;
import io.github.aindriub.dataprism.core.spi.DataRequest;
import io.github.aindriub.dataprism.core.spi.DataSourceAdapter;
import io.github.aindriub.dataprism.core.model.FieldProtection;
import io.github.aindriub.dataprism.core.spi.KeyNamespace;
import io.github.aindriub.dataprism.core.model.ModelDescription;
import io.github.aindriub.dataprism.core.spi.PassThroughIdentityResolver;
import io.github.aindriub.dataprism.core.spi.ScrubbingEngine;
import io.github.aindriub.dataprism.core.spi.SourceDescription;
import io.github.aindriub.dataprism.orchestration.DefaultContextOrchestrator;
import io.github.aindriub.dataprism.orchestration.NamespaceCorrelationService;
import io.github.aindriub.dataprism.orchestration.OrchestrationOptions;
import io.github.aindriub.dataprism.orchestration.ParameterFingerprinter;
import io.github.aindriub.dataprism.orchestration.SourceAliasing;
import io.github.aindriub.dataprism.orchestration.SourceCircuitBreaker;
import io.github.aindriub.dataprism.orchestration.SourceFanOut;
import io.github.aindriub.dataprism.orchestration.SourceFanOutOptions;
import io.github.aindriub.dataprism.orchestration.catalog.CatalogQueries;
import io.github.aindriub.dataprism.orchestration.catalog.PagingSettings;
import io.github.aindriub.dataprism.orchestration.catalog.RealNamesPolicy;
import io.github.aindriub.dataprism.orchestration.catalog.SourceCatalog;
import io.github.aindriub.dataprism.orchestration.catalog.SourceVisibility;
import io.github.aindriub.dataprism.orchestration.links.KeyResolvers;
import io.github.aindriub.dataprism.orchestration.links.ResolverInvoker;
import io.github.aindriub.dataprism.pseudonymisation.HmacValueTokenSource;
import io.github.aindriub.dataprism.security.AuthenticatedCaller;
import io.github.aindriub.dataprism.security.AuthorizationService;
import io.github.aindriub.dataprism.security.CaseAuthorizer;
import io.github.aindriub.dataprism.security.ClientAllowlist;
import io.github.aindriub.dataprism.security.PurposeValidator;
import io.github.aindriub.dataprism.security.ScopeResolver;
import io.github.aindriub.dataprism.security.SecurityPolicy;
import io.github.aindriub.dataprism.security.ToolInvocation;
import io.github.aindriub.dataprism.validation.SensitivePatternValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A caller uses a source through a tool only if one role it holds grants both (354). Every case runs the whole
 * stack: the authorisation service, the scope resolver, the orchestrator, the catalog queries and the five tools.
 */
class SourceGrantEnforcementTest {

    private static final String GET = "get_entity_context";
    private static final String COMPARE = "compare_entity_sources";
    private static final List<String> ENTITY_TOOLS = List.of(GET, COMPARE);
    private static final Set<String> ALL_TOOLS = Set.of(Capability.GET_ENTITY_CONTEXT,
            Capability.COMPARE_ENTITY_SOURCES, Capability.LIST_SOURCES, Capability.DESCRIBE_SOURCE, Capability.FOLLOW);
    private static final Instant SCOPE_END = ListSourcesToolTest.FIXED.instant().plus(Duration.ofHours(8));

    private record Thing(String id) {
    }

    /** The roles of a policy and the sources each names; the caller holds every one of them. */
    private static final class Policy {
        final Map<String, Set<String>> roles = new LinkedHashMap<>();
        final Map<String, Set<String>> sources = new LinkedHashMap<>();

        Policy role(String name, Set<String> capabilities, String... patterns) {
            roles.put(name, capabilities);
            if (patterns.length > 0) {
                sources.put(name, Set.of(patterns));
            }
            return this;
        }
    }

    private static Policy policy() {
        return new Policy();
    }

    /** One server over one policy. Two worlds share their keys and clock, so a link outlives a policy change. */
    private static final class World implements AutoCloseable {
        final List<AuditEvent> audited = new CopyOnWriteArrayList<>();
        final List<String> fetched = new CopyOnWriteArrayList<>();
        final LinkKeys keys = new LinkKeys(new ListSourcesToolTest.MapKeys(), "link-key", "pseudo-key");
        final LinkCodec codec = new LinkCodec(
                new LinkSettings("link-key", Optional.empty(), 1024, true, Duration.ofSeconds(30)), keys,
                ListSourcesToolTest.FIXED);
        final SourceAliasing aliasing = new SourceAliasing(new HmacValueTokenSource(ListSourcesToolTest.KEYS));
        final AuthenticatedCaller caller;
        final AuthorizationService authz;
        final ScopeResolver scopes;
        final FollowToolTest.Peer peer;
        private boolean hasRecords = true;

        World(Policy policy, String... sourceNames) {
            caller = new AuthenticatedCaller("principal-1", "client-1", policy.roles.keySet(), "demonstration",
                    "case-1", null);
            List<DataSourceAdapter<?>> adapters = new ArrayList<>();
            for (String name : sourceNames) {
                adapters.add(adapter(name));
            }
            AuditRecorder audit = new AuditRecorder(audited::add, ListSourcesToolTest.FIXED, "test-mcp");
            ScrubbingEngine engine = engine();
            LinkAttemptLimiter limiter =
                    new InMemoryLinkAttemptLimiter(1, Duration.ofMinutes(10), ListSourcesToolTest.FIXED);
            SourceCatalog catalog = SourceCatalog.build(adapters, Map.of());
            RealNamesPolicy realNames = new RealNamesPolicy(List.of("*"));
            var resolver = new DefaultFieldMetadataResolver();
            OrchestrationOptions options = OrchestrationOptions.defaults().withCatalog(catalog)
                    .withRealNames(realNames)
                    .withFollow(new OrchestrationOptions.FollowSettings(new LinkAttemptGate(codec, limiter), keys,
                            new KeyResolvers(List.of()), new ResolverInvoker(PrivacyMetrics.none()), 5,
                            Duration.ofSeconds(2), 1));
            DefaultContextOrchestrator orchestrator = new DefaultContextOrchestrator(adapters, engine, resolver,
                    List.of(new SensitivePatternValidator()), (subjectId, namespace, ctx) -> "SUBJ-1",
                    new ParameterFingerprinter(ListSourcesToolTest.KEYS), audit, new PassThroughIdentityResolver(),
                    new SourceFanOut(SourceCircuitBreaker.disabled(), java.time.Clock.systemUTC(),
                            SourceFanOutOptions.defaults()),
                    new InMemoryScopeBudget(), RequestLimits.DEFAULT, new NamespaceCorrelationService(resolver),
                    aliasing, PrivacyMetrics.none(), options);
            CatalogQueries queries = new CatalogQueries(catalog, SourceVisibility.allowAll(), aliasing, realNames,
                    orchestrator, List.of(new SensitivePatternValidator()),
                    new PagingSettings(1, 100, Duration.ofMinutes(15)),
                    new CatalogQueries.PageLinks(codec, keys, new LinkAttemptGate(codec, limiter)), true,
                    PrivacyMetrics.none(), ListSourcesToolTest.FIXED);
            authz = new AuthorizationService(
                    new SecurityPolicy(Set.of("demonstration"), policy.roles, policy.sources), "DEFAULT",
                    PrivacyScopeType.INVESTIGATION, ClientAllowlist.unrestricted());
            scopes = new ScopeResolver(
                    PseudonymisationVersion.HMAC_SHA256_V1.withKey("key-1").withVocabulary("vocab-1"),
                    Duration.ofHours(8), new PurposeValidator(Set.of("demonstration")), CaseAuthorizer.tokenTrusted());
            peer = new FollowToolTest.Peer(DataPrismMcpServer.Wiring.of(orchestrator, authz, scopes,
                    PrivacyMetrics.none(), audit, ListSourcesToolTest.FIXED, caller,
                    ToolOptions.defaults().noAdmission().build(), queries, 1024, true));
        }

        private DataSourceAdapter<Thing> adapter(String name) {
            return new DataSourceAdapter<>() {
                @Override
                public String sourceName() {
                    return name;
                }

                @Override
                public Class<Thing> responseType() {
                    return Thing.class;
                }

                @Override
                public SourceDescription description() {
                    return new SourceDescription(Set.of("PARCEL"), null, null,
                            List.of(new KeyNamespace("parcel-ref")), null, null);
                }

                @Override
                public Thing fetch(DataRequest request) {
                    fetched.add(name);
                    return hasRecords ? new Thing("1") : null;
                }
            };
        }

        private static ScrubbingEngine engine() {
            return new ScrubbingEngine() {
                @Override
                public ScrubResult scrub(Object source, PrivacyContext context) {
                    return new ScrubResult(JsonMapper.builder().build().createObjectNode().put("note", "ok"), Set.of());
                }

                @Override
                public Optional<ModelDescription> describe(Class<?> model, PrivacyContext context, boolean links) {
                    return Optional.of(new ModelDescription(
                            List.of(new FieldProtection("id", FieldProtection.Protection.VERBATIM, null, null)),
                            ModelDescription.Undeclared.REFUSE));
                }
            };
        }

        FollowToolTest.Answer entity(String tool, String... targets) {
            Map<String, Object> arguments = new LinkedHashMap<>();
            arguments.put("entityType", "PARCEL");
            arguments.put("subjectId", "P-1");
            if (targets.length > 0) {
                arguments.put("targetSources", List.of(targets));
            }
            return peer.call(tool, arguments);
        }

        FollowToolTest.Answer list(Object... keyValues) {
            return peer.call("list_sources", ListSourcesToolTest.args(keyValues));
        }

        FollowToolTest.Answer describe(String label) {
            return peer.call("describe_source", Map.of("source", label));
        }

        private PrivacyContext context() {
            String anyTool = authz.authorize(caller, new ToolInvocation(GET, Capability.GET_ENTITY_CONTEXT)).allowed()
                    ? Capability.GET_ENTITY_CONTEXT : Capability.FOLLOW;
            return scopes.resolve(caller, authz.authorize(caller, new ToolInvocation("t", anyTool)),
                    ListSourcesToolTest.FIXED).privacyContext();
        }

        String alias(String source) {
            return aliasing.aliasFor(source, context());
        }

        /** A direct link to {@code target}, as {@code get_entity_context} seals one, under its label then. */
        String link(String targetLabel) {
            SealResult sealed = codec.sealDetailed(new FollowPayload(new byte[8], ListSourcesToolTest.FIXED.instant(),
                            "parcel-ref", Optional.empty(), "P-1".getBytes(StandardCharsets.UTF_8), targetLabel,
                            LinkRelation.DIRECT),
                    new LinkBinding(context().scopeId(), caller.principalId(), SCOPE_END, SCOPE_END));
            return ((SealResult.Issued) sealed).link().token();
        }

        AuditEvent lastEvent() {
            return audited.get(audited.size() - 1);
        }

        @Override
        public void close() {
            peer.close();
        }
    }

    private static List<String> listed(FollowToolTest.Answer answer) {
        assertThat(answer.isError()).as(answer.text()).isFalse();
        List<String> labels = new ArrayList<>();
        answer.result().get("structuredContent").get("sources").forEach(s -> labels.add(s.get("source").asString()));
        return labels;
    }

    private static List<String> answered(FollowToolTest.Answer answer) {
        assertThat(answer.isError()).as(answer.text()).isFalse();
        return List.copyOf(answer.result().get("structuredContent").get("sources").propertyNames());
    }

    private static void assertRefused(World world, FollowToolTest.Answer answer, String code, String key,
                                      String audited) {
        assertThat(answer.isError()).as(answer.text()).isTrue();
        assertThat(world.lastEvent().policyDecision()).isEqualTo("DENY:" + code);
        assertThat(world.lastEvent().fieldDispositions()).containsEntry(key, "REFUSED:" + audited);
    }

    // -- AC1: one role must grant both ----------------------------------------------------------

    /** Role A reads public sources; role B lists hr sources. Neither allows reading an hr source. */
    private static Policy twoRoles() {
        return policy()
                .role("reader", Set.of(Capability.GET_ENTITY_CONTEXT, Capability.COMPARE_ENTITY_SOURCES,
                        Capability.DESCRIBE_SOURCE), "public-*")
                .role("lister", Set.of(Capability.LIST_SOURCES), "hr-*");
    }

    @Test
    @DisplayName("sources of one role do not combine with the tool of another: untargeted, only public is asked")
    void untargetedDoesNotCombineRoles() {
        try (World world = new World(twoRoles(), "public-news", "hr-pay")) {
            for (String tool : ENTITY_TOOLS) {
                world.fetched.clear();
                FollowToolTest.Answer answer = world.entity(tool);

                assertThat(answer.isError()).as(answer.text()).isFalse();
                assertThat(world.fetched).containsExactly("public-news");
                assertThat(answer.text()).doesNotContain(world.alias("hr-pay"));
            }
        }
    }

    @Test
    @DisplayName("targeting an hr source is refused as not permitted, on both entity tools")
    void targetedIsRefused() {
        try (World world = new World(twoRoles(), "public-news", "hr-pay")) {
            for (String tool : ENTITY_TOOLS) {
                FollowToolTest.Answer answer = world.entity(tool, world.alias("hr-pay"));

                assertThat(answer.text()).isEqualTo("refused: SOURCE_NOT_AVAILABLE at $");
                assertRefused(world, answer, "SOURCE_NOT_AVAILABLE", "catalog", "CATALOG_SOURCE_NOT_PERMITTED");
            }
            assertThat(world.fetched).isEmpty();
        }
    }

    @Test
    @DisplayName("describe_source refuses a source that only another tool's role grants")
    void describeIsRefused() {
        try (World world = new World(twoRoles(), "public-news", "hr-pay")) {
            assertThat(world.describe(world.alias("public-news")).isError()).isFalse();

            FollowToolTest.Answer answer = world.describe(world.alias("hr-pay"));

            assertThat(answer.text()).contains("SOURCE_NOT_AVAILABLE");
            assertRefused(world, answer, "SOURCE_NOT_AVAILABLE", "catalog", "CATALOG_SOURCE_NOT_PERMITTED");
        }
    }

    // -- AC6: each tool its own grant -----------------------------------------------------------

    @Test
    @DisplayName("list_sources and get_entity_context each show the sources of their own grant")
    void eachToolUsesItsOwnGrant() {
        try (World world = new World(twoRoles(), "public-news", "hr-pay")) {
            assertThat(listed(world.list())).containsExactly(world.alias("hr-pay"));
            assertThat(answered(world.entity(GET))).containsExactly(world.alias("public-news"));
        }
    }

    @Test
    @DisplayName("compare_entity_sources and get_entity_context each ask the sources of their own grant")
    void theEntityToolsDoNotShareAGrant() {
        Policy split = policy()
                .role("reader", Set.of(Capability.GET_ENTITY_CONTEXT), "public-*")
                .role("comparer", Set.of(Capability.COMPARE_ENTITY_SOURCES), "hr-*");
        try (World world = new World(split, "public-news", "hr-pay")) {
            assertThat(answered(world.entity(GET))).containsExactly(world.alias("public-news"));
            assertThat(world.fetched).containsExactly("public-news");
            world.fetched.clear();

            assertThat(world.entity(COMPARE).isError()).isFalse();
            assertThat(world.fetched).containsExactly("hr-pay");
        }
    }

    @Test
    @DisplayName("a link to a source that follow may not use is refused, though get_entity_context may use it")
    void followRefusesALinkItsGrantDoesNotCover() {
        Policy narrow = policy()
                .role("reader", Set.of(Capability.GET_ENTITY_CONTEXT), "*")
                .role("follower", Set.of(Capability.FOLLOW), "public-*");
        try (World world = new World(narrow, "public-news", "hr-pay")) {
            assertThat(answered(world.entity(GET))).contains(world.alias("hr-pay"));
            world.fetched.clear();

            FollowToolTest.Answer answer = world.peer.follow(world.link(world.alias("hr-pay")));

            assertThat(answer.text()).isEqualTo("The link is not valid.");
            assertRefused(world, answer, "LINK_INVALID", "link", "LINK_TARGET_NOT_PERMITTED");
            assertThat(world.fetched).isEmpty();
        }
    }

    @Test
    @DisplayName("a follow refused for its target is not counted against the caller's link attempts")
    void refusedTargetIsNotCounted() {
        Policy narrow = policy().role("follower", Set.of(Capability.FOLLOW), "public-*");
        try (World world = new World(narrow, "public-news", "hr-pay")) {
            // The limiter allows one failed attempt: a counted refusal would exhaust it.
            for (int i = 0; i < 3; i++) {
                assertRefused(world, world.peer.follow(world.link(world.alias("hr-pay"))), "LINK_INVALID", "link",
                        "LINK_TARGET_NOT_PERMITTED");
            }

            assertThat(world.peer.follow(world.link(world.alias("public-news"))).isError()).isFalse();
            assertThat(world.fetched).containsExactly("public-news");
        }
    }

    // -- AC5: the rows with no permitted source -------------------------------------------------

    @Test
    @DisplayName("list_sources with no permitted source answers an empty list, audited ALLOW")
    void listWithNothingPermittedIsEmpty() {
        try (World world = new World(policy().role("lister", Set.of(Capability.LIST_SOURCES), "nothing-*"),
                "public-news", "hr-pay")) {
            assertThat(listed(world.list())).isEmpty();
            assertThat(world.lastEvent().policyDecision()).isEqualTo("ALLOW");
        }
    }

    @Test
    @DisplayName("an untargeted call with no permitted source is SOURCE_NOT_AVAILABLE, the same whether a hidden "
            + "source serves the type or none does")
    void untargetedWithNothingPermitted() {
        Policy policy = policy().role("reader",
                Set.of(Capability.GET_ENTITY_CONTEXT, Capability.COMPARE_ENTITY_SOURCES), "public-*");
        try (World hidden = new World(policy, "hr-pay"); World empty = new World(policy)) {
            for (String tool : ENTITY_TOOLS) {
                FollowToolTest.Answer first = hidden.entity(tool);
                FollowToolTest.Answer second = empty.entity(tool);

                assertThat(first.text()).isEqualTo("refused: SOURCE_NOT_AVAILABLE at $");
                assertThat(second.withoutCorrelation()).isEqualTo(first.withoutCorrelation());
                for (World world : List.of(hidden, empty)) {
                    assertRefused(world, first, "SOURCE_NOT_AVAILABLE", "catalog", "CATALOG_NO_PERMITTED_SOURCE");
                    assertThat(world.fetched).isEmpty();
                }
            }
        }
    }

    @Test
    @DisplayName("a permitted source with no record is still NO_SOURCE_DATA")
    void permittedSourceWithNoRecord() {
        Policy policy = policy().role("reader",
                Set.of(Capability.GET_ENTITY_CONTEXT, Capability.COMPARE_ENTITY_SOURCES), "public-*");
        try (World world = new World(policy, "public-news", "hr-pay")) {
            world.hasRecords = false;
            for (String tool : ENTITY_TOOLS) {
                FollowToolTest.Answer answer = world.entity(tool);

                assertThat(answer.text()).isEqualTo("refused: NO_SOURCE_DATA at PARCEL");
                assertThat(world.lastEvent().policyDecision()).isEqualTo("DENY:NO_SOURCE_DATA");
                assertThat(world.lastEvent().fieldDispositions()).doesNotContainKey("catalog");
            }
        }
    }

    // -- AC7: a policy that narrows -------------------------------------------------------------

    private static Policy followPolicy(String... patterns) {
        return policy().role("investigator", ALL_TOOLS, patterns);
    }

    @Test
    @DisplayName("a follow link issued before a policy narrows is refused after it")
    void followLinkDoesNotSurviveANarrowing() {
        String link;
        try (World before = new World(followPolicy("*"), "public-news", "hr-pay")) {
            link = before.link(before.alias("hr-pay"));
            assertThat(before.peer.follow(link).isError()).isFalse();
        }
        try (World after = new World(followPolicy("public-*"), "public-news", "hr-pay")) {
            FollowToolTest.Answer answer = after.peer.follow(link);

            assertThat(answer.text()).isEqualTo("The link is not valid.");
            assertRefused(after, answer, "LINK_INVALID", "link", "LINK_TARGET_NOT_PERMITTED");
            assertThat(after.fetched).isEmpty();
        }
    }

    @Test
    @DisplayName("a list_sources page link issued before a policy narrows is refused after it")
    void pageLinkDoesNotSurviveANarrowing() {
        String page;
        try (World before = new World(followPolicy("*"), "public-news", "hr-pay")) {
            JsonNode first = before.list().result().get("structuredContent");
            page = first.get("page").get("next").asString();
            assertThat(listed(before.list("page", page))).hasSize(1);
        }
        try (World after = new World(followPolicy("public-*"), "public-news", "hr-pay")) {
            FollowToolTest.Answer answer = after.list("page", page);

            assertThat(answer.text()).isEqualTo("The link is not valid.");
            assertRefused(after, answer, "LINK_INVALID", "link", "LINK_CATALOG_CHANGED");
        }
    }

    // -- AC8: real names ------------------------------------------------------------------------

    /** One role grants the source, another only the right to see real names. */
    private static Policy namesFromAnotherRole() {
        return policy()
                .role("investigator", ALL_TOOLS, "public-*")
                .role("auditor", Set.of(Capability.EXPOSE_SOURCE_NAMES));
    }

    @Test
    @DisplayName("EXPOSE_SOURCE_NAMES from one role shows real names for the sources that another grants")
    void realNamesForGrantedSources() {
        try (World world = new World(namesFromAnotherRole(), "public-news", "hr-pay")) {
            assertThat(listed(world.list())).containsExactly("public-news");
            assertThat(answered(world.entity(GET))).containsExactly("public-news");
            assertThat(world.describe("public-news").isError()).isFalse();
            assertThat(world.peer.follow(world.link("public-news")).isError()).isFalse();
        }
    }

    @Test
    @DisplayName("EXPOSE_SOURCE_NAMES shows and reaches no source that no role grants")
    void noRealNamesForOtherSources() {
        try (World world = new World(namesFromAnotherRole(), "public-news", "hr-pay")) {
            assertThat(world.list().text()).doesNotContain("hr-pay");
            assertThat(world.entity(GET).text()).doesNotContain("hr-pay");
            assertRefused(world, world.entity(GET, "hr-pay"), "SOURCE_NOT_AVAILABLE", "catalog",
                    "CATALOG_SOURCE_NOT_PERMITTED");
            assertRefused(world, world.describe("hr-pay"), "SOURCE_NOT_AVAILABLE", "catalog",
                    "CATALOG_SOURCE_NOT_PERMITTED");
            assertRefused(world, world.peer.follow(world.link("hr-pay")), "LINK_INVALID", "link",
                    "LINK_TARGET_NOT_PERMITTED");
            assertThat(world.fetched).containsExactly("public-news");
        }
    }
}
