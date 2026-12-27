package io.github.aindriub.dataprism.hazelcast;

import io.github.aindriub.dataprism.core.metrics.PrivacyMetrics;
import io.github.aindriub.dataprism.hazelcast.PauseDocument.Doc;
import io.github.aindriub.dataprism.hazelcast.seal.Opened;
import io.github.aindriub.dataprism.hazelcast.seal.ServingGate;

import static org.assertj.core.api.Assertions.assertThat;

/** What a resume or a scope end on one member needs of its peers' cards. */
final class PeerCards {

    private PeerCards() {
    }

    /** The authentic pause document now stored by the cluster of {@code on}. */
    static Doc document(PrivacyCluster on) {
        String key = on.keyedNames().mapKey(PrivacyCluster.OVERSIGHT_MAP, PauseDocument.CANONICAL);
        Object stored = on.instance().getMap(PrivacyCluster.OVERSIGHT_MAP).get(key);
        Opened opened = IdentityMaps.sealerFor(on, PrivacyMetrics.none(), ServingGate.open())
                .open(PrivacyCluster.OVERSIGHT_MAP, key, (String) stored);
        assertThat(opened.outcome()).isEqualTo(Opened.Outcome.AUTHENTIC);
        return Doc.decode(opened.plaintext());
    }

    /**
     * A peer whose card still shows an earlier digest, because its card write lags, is not covered and the caller's
     * pause step refuses. The cards are asynchronous and real, so wait on that state, bounded and asserted: the main
     * document and the cards of every member are ticked until {@code reader}'s completed look shows every peer at the
     * stored digest.
     */
    static void awaitCoverTheStoredDocument(PrivacyCluster reader, PrivacyCluster... members) {
        PauseDocument.Digest stored = document(reader).digest();
        assertThat(MemberCardTest.Fixture.await(30, () -> {
            for (int i = 0; i < members.length; i++) {
                // The member's main document merges what is stored (its tick), then its card reports the digest.
                Object main = members[i].instance().getUserContext()
                        .get(HazelcastOversightState.MAIN_DOCUMENT_CONTEXT_KEY);
                if (main instanceof PauseDocument document) {
                    document.tick();
                }
                HazelcastOversightTest.tickCardsAndWait(members[i], "member " + i);
            }
            PauseDocument.PeerView view = MemberCards.peers(reader).snapshot();
            return view.lookCompleted() && view.unverifiedCount() == 0 && !view.peerDigests().isEmpty()
                    && view.peerDigests().values().stream().allMatch(stored::equals);
        })).as("every peer card of the reader shows the stored document's digest").isTrue();
    }
}
