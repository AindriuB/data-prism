package io.github.aindriub.dataprism.orchestration.links;

import io.github.aindriub.dataprism.core.refusal.PrivacyRefusedException;
import io.github.aindriub.dataprism.core.spi.KeyResolver;
import io.github.aindriub.dataprism.core.spi.SourceCallRefusedException;
import io.github.aindriub.dataprism.orchestration.SourceResult;
import io.github.aindriub.dataprism.orchestration.links.FollowTest.FollowRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A follow whose read the adapter refuses before sending: a refused item, and the code when nothing answered. */
@Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class FollowPreSendRefusalTest {

    private static final String CODE = "SOURCE_PATH_NOT_ALLOWED";

    private static FollowRig rig(List<String> keys) {
        FollowRig rig = new FollowRig().source("parcel-api", new LinkBuilderTest.Plain("alpha"), "parcel-ref")
                .source("depot-api", new LinkBuilderTest.Plain("unused"), "depot-ref")
                .resolver("parcel-to-depot", "parcel-ref", "depot-ref",
                        key -> new KeyResolver.Resolution(keys, false));
        for (String key : keys) {
            rig.records.put(key, new LinkBuilderTest.Plain("note-" + key));
        }
        return rig;
    }

    private static String link(FollowRig rig) {
        return rig.translated("depot-api", "parcel-ref", "parcel-to-depot", "P-1");
    }

    @Test
    void whenNoItemAnsweredTheFollowIsRefusedWithTheCodeAndEachItemIsAudited() {
        FollowRig rig = rig(List.of("K-1", "K-2"));
        rig.fetchFailure = key -> new SourceCallRefusedException(CODE, "source depot-api refused");

        PrivacyRefusedException refused = FollowTest.refusal(rig, link(rig));

        assertThat(refused.code()).isEqualTo(CODE);
        assertThat(rig.lastAudit().policyDecision()).isEqualTo("DENY:" + CODE);
        assertThat(rig.lastAudit().fieldDispositions()).containsEntry("depot-api[0]:<refused>", "REFUSED:" + CODE)
                .containsEntry("depot-api[1]:<refused>", "REFUSED:" + CODE);
    }

    @Test
    void aRefusedItemBesideAnAnsweredOneIsOmittedAndTheAnsweredOneIsReturned() {
        FollowRig rig = rig(List.of("K-1", "K-2"));
        rig.fetchFailure = key -> key.equals("K-1") ? new SourceCallRefusedException(CODE, "refused") : null;

        SourceResult result = rig.follow(link(rig)).sources().get(rig.label("depot-api"));

        assertThat(result.status()).isEqualTo("ANSWERED");
        assertThat(result.items()).hasSize(1);
        assertThat(rig.lastAudit().policyDecision()).isEqualTo("ALLOW");
        assertThat(rig.lastAudit().fieldDispositions().entrySet())
                .filteredOn(e -> e.getKey().endsWith(":<refused>"))
                .singleElement().satisfies(e -> assertThat(e.getValue()).isEqualTo("REFUSED:" + CODE));
    }
}
