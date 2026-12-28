package io.github.aindriub.dataprism.loadtest;

import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ScopeRotationCallTest {

    private static final Scenario SCENARIO = new Scenario("t", 3, null,
            new Scenario.Load(1, 1, 0, 0, 0, 30, 0), null, 1, 0, null, new Scenario.Mix(0, 1, 1, 1, 1, 0), null);

    private static McpSchema.CallToolResult answer(McpSchema.CallToolRequest request, int scope) {
        String body = switch (request.name()) {
            case "list_sources" -> "{\"sources\":[{\"source\":\"label-" + scope + "\"}],"
                    + "\"page\":{\"last\":false,\"next\":\"page-" + scope + "\"}}";
            default -> "{\"sources\":{},\"_links\":[{\"link\":\"bGluaw" + scope + "\"}]}";
        };
        return McpSchema.CallToolResult.builder().addTextContent(body).isError(false).build();
    }

    @Test
    void afterARotationNothingTheOldScopeOfferedIsSent() {
        AtomicLong clock = new AtomicLong();
        CredentialRotation credentials = new CredentialRotation((lifetime, caseId) -> "token-" + caseId,
                Duration.ofHours(12), Duration.ofHours(8), clock::get);
        credentials.token();
        MixedCalls.State state = new MixedCalls.State();
        AtomicReference<String> pinned = new AtomicReference<>();
        List<String> sent = new ArrayList<>();
        for (long index = 0; index < 400; index++) {
            if (index == 200) {
                clock.set(Duration.ofHours(7).toNanos());
            }
            LoadDriver.scopedCall(credentials, pinned::set, request -> {
                int scope = pinned.get().endsWith("-1") ? 1 : 2;
                if (scope == 2) {
                    sent.add(request.arguments().toString());
                }
                return answer(request, scope);
            }, state, SCENARIO, "s", index, 0, () -> 0L, (operation, subject, reads) -> outcome -> { });
        }

        assertThat(sent).isNotEmpty().noneMatch(arguments ->
                arguments.contains("label-1") || arguments.contains("page-1") || arguments.contains("bGluaw1"));
        assertThat(sent).anyMatch(arguments -> arguments.contains("label-2"));
    }

    @Test
    void theObserverIsToldTheOperationItsSubjectAndTheSourcesItReads() {
        CredentialRotation credentials = new CredentialRotation((lifetime, caseId) -> "token",
                Duration.ofHours(12), Duration.ofHours(8), () -> 0L);
        MixedCalls.State state = new MixedCalls.State();
        List<String> told = new ArrayList<>();
        Scenario linked = new Scenario("t", 3, null, new Scenario.Load(1, 1, 0, 0, 0, 30, 0), null, 1, 0, null,
                new Scenario.Mix(1, 0, 0, 0, 0, 0), null);
        Scenario follow = new Scenario("t", 3, null, new Scenario.Load(1, 1, 0, 0, 0, 30, 0), null, 1, 0, null,
                new Scenario.Mix(0, 0, 0, 0, 1, 0), null);
        for (Scenario scenario : List.of(linked, follow)) {
            LoadDriver.scopedCall(credentials, token -> { }, request -> answer(request, 1), state, scenario,
                    scenario == linked ? "first" : "second", 0, 0, () -> 0L, (operation, subject, reads) -> {
                        told.add(operation + " " + subject + " " + reads);
                        return outcome -> { };
                    });
        }

        // A link is charged to the subject whose context offered it, not to the call's own.
        assertThat(told).containsExactly("entityContext first -1", "follow first 1");
    }

    @Test
    void aFailedMintIsOneRecordedFailureAndKeepsTheScope() {
        AtomicLong mints = new AtomicLong();
        AtomicLong clock = new AtomicLong();
        CredentialRotation credentials = new CredentialRotation((lifetime, caseId) -> {
            if (mints.incrementAndGet() == 2) {
                throw new java.io.IOException("issuer restarting");
            }
            return "token-" + caseId;
        }, Duration.ofHours(12), Duration.ofHours(8), clock::get);
        credentials.token();
        clock.set(Duration.ofHours(7).toNanos());
        MixedCalls.State state = new MixedCalls.State();
        List<String> pinned = new ArrayList<>();

        LoadDriver.Scoped failed = LoadDriver.scopedCall(credentials, pinned::add, request -> answer(request, 1),
                state, SCENARIO, "s", 0, 0, () -> 0L, LoadDriver.CallObserver.NONE);

        assertThat(failed.called().outcome().completed()).isFalse();
        assertThat(failed.called().operation()).isNotNull();
        assertThat(failed.scope()).isEqualTo(1);
        assertThat(pinned).isEmpty();
        // The next call mints again, and only then is the new scope live.
        LoadDriver.Scoped next = LoadDriver.scopedCall(credentials, pinned::add, request -> answer(request, 2),
                state, SCENARIO, "s", 1, 0, () -> 0L, LoadDriver.CallObserver.NONE);
        assertThat(next.scope()).isEqualTo(2);
        assertThat(pinned).containsExactly("token-" + TokenIssuer.CASE_ID_PREFIX + 2);
        assertThat(credentials.scopeRotations()).isEqualTo(1);
    }
}
