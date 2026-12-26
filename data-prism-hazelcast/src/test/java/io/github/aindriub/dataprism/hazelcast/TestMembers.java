package io.github.aindriub.dataprism.hazelcast;

import com.hazelcast.config.Config;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;
import io.github.aindriub.dataprism.hazelcast.seal.ClusterKeys;
import io.github.aindriub.dataprism.hazelcast.seal.KeyedNames;
import io.github.aindriub.dataprism.oversight.ApprovalRequest;
import io.github.aindriub.dataprism.oversight.ApprovalRequest.Kind;
import io.github.aindriub.dataprism.oversight.ApprovalRequest.Status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Consumer;

/** Starts loopback members for the cluster tests, on ports no other build is given. */
public final class TestMembers {

    static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");

    /** The one set of keys every multi-member test shares: fixed test bytes, never real key material. */
    static final ClusterKeys KEYS = keys("test-cluster-1", "test-name-1");

    /** The keyed map and lock keys of the members above: what a test recomputes a raw key from. */
    static final ScopeKeys SCOPE_KEYS = new ScopeKeys(new KeyedNames(KEYS));

    /** The trusted-network declaration a joining or multi-member test instance is built with (task 287). */
    static final ClusterSecuritySettings TRUSTED = ClusterSecuritySettings.defaults()
            .withTrustedNetwork(true, List.of(), true);

    private TestMembers() {
    }

    /**
     * Keys made of fixed test bytes. The material does not depend on the ids: every call gives the same cluster key
     * bytes and the same name key bytes, so members of one test agree whatever ids they pass.
     */
    static ClusterKeys keys(String clusterKeyId, String nameKeyId) {
        return new ClusterKeys(clusterKeyId, filled('c'), null, null, null, null, nameKeyId, filled('n'));
    }

    private static byte[] filled(char c) {
        byte[] out = new byte[32];
        java.util.Arrays.fill(out, (byte) c);
        return out;
    }

    /** A member that lists {@code peers} to join, with no split-brain protection unless {@code quorum} says so. */
    static PrivacyCluster member(String clusterName, int port, List<String> peers, OptionalInt quorum) {
        Config config = ClusterMembership.tcpIp(clusterName, peers).withPort(port)
                .withInterface("127.0.0.1").toConfig();
        return PrivacyCluster.embedded(quickBackups(config), false, quorum, PendingSweeper.DEFAULT_INTERVAL, KEYS, TRUSTED);
    }

    /**
     * Bounds the wait for a backup acknowledgement lost while a second member joins; the default is 5 s. Set on a
     * member's own config, never as a system property: a test pins the default.
     */
    public static Config quickBackups(Config config) {
        return config.setProperty("hazelcast.operation.backup.timeout.millis", "1000");
    }

    /**
     * The member list of the first member of a cluster: itself alone, so it does not wait for a peer that is not up
     * yet. Once any instance is running, {@code peers} unchanged.
     */
    static List<String> reachable(int port, List<String> peers) {
        return Hazelcast.getAllHazelcastInstances().isEmpty() ? List.of("127.0.0.1:" + port) : peers;
    }

    /**
     * The one tear-down of the cluster tests: stops the newest member first, because a survivor of the oldest spends
     * about a second claiming mastership. A wrapper is closed just before its instance is stopped. Nulls are skipped.
     */
    public static void closeNewestFirst(List<PrivacyCluster> wrappers, Collection<HazelcastInstance> instances,
                                 Consumer<HazelcastInstance> stop) {
        Set<HazelcastInstance> all = new LinkedHashSet<>(instances);
        wrappers.stream().filter(Objects::nonNull).forEach(w -> all.add(instanceOf(w)));
        all.remove(null);
        List<HazelcastInstance> order = new ArrayList<>(all);
        Collections.reverse(order);
        order.sort(Comparator.comparingInt(TestMembers::joinPosition).reversed());
        for (HazelcastInstance instance : order) {
            for (int i = wrappers.size() - 1; i >= 0; i--) {
                if (wrappers.get(i) != null && instanceOf(wrappers.get(i)) == instance) {
                    wrappers.get(i).close();
                }
            }
            stop.accept(instance);
        }
        for (PrivacyCluster wrapper : wrappers) {
            if (wrapper != null && instanceOf(wrapper) == null) {
                wrapper.close();
            }
        }
    }

    /** The wrapper's instance, or null for a wrapper that has refused and no longer hands it out. */
    private static HazelcastInstance instanceOf(PrivacyCluster wrapper) {
        try {
            return wrapper.instance();
        } catch (PrivacyClusterRefusal refused) {
            return null;
        }
    }

    /** As above, for members that own their instances: closing the wrapper stops the instance. */
    static void close(PrivacyCluster... members) {
        closeNewestFirst(Arrays.asList(members), List.of(), instance -> { });
    }

    /** As {@link #closeNewestFirst}, for every instance still running in this JVM. */
    static void shutdownAll() {
        closeNewestFirst(List.of(), Hazelcast.getAllHazelcastInstances(), HazelcastInstance::shutdown);
        Hazelcast.shutdownAll();
    }

    /** Where the local member stands in its cluster's member list, oldest first; -1 once it has stopped. */
    private static int joinPosition(HazelcastInstance instance) {
        if (!instance.getLifecycleService().isRunning()) {
            return -1;
        }
        return List.copyOf(instance.getCluster().getMembers()).indexOf(instance.getCluster().getLocalMember());
    }

    /** Two members that join each other. */
    static PrivacyCluster[] pair(String clusterName, OptionalInt quorum) {
        int first = FreePorts.consecutive(2);
        List<String> both = List.of("127.0.0.1:" + first, "127.0.0.1:" + (first + 1));
        PrivacyCluster a = member(clusterName, first, List.of(both.get(0)), quorum);
        PrivacyCluster b = member(clusterName, first + 1, both, quorum);
        if (!settled(30, a, b)) {
            close(a, b);
            throw new IllegalStateException("the pair did not settle within 30 s");
        }
        return new PrivacyCluster[]{a, b};
    }

    /**
     * Waits until every member lists all of {@code members} and reports its partitions safe, for at most
     * {@code seconds}. The second member joins after the first has written, so partitions are still migrating when a
     * start-up returns; a lock taken meanwhile can wait past the default cluster-lock bound. A precondition of a
     * fixture, never a retried assertion.
     */
    static boolean settled(int seconds, PrivacyCluster... members) {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(seconds);
        while (true) {
            boolean all = true;
            for (PrivacyCluster member : members) {
                all &= member.instance().getCluster().getMembers().size() == members.length
                        && member.instance().getPartitionService().isClusterSafe();
            }
            if (all) {
                return true;
            }
            if (System.nanoTime() > deadline) {
                return false;
            }
            java.util.concurrent.locks.LockSupport.parkNanos(java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(20));
        }
    }

    /** The keys of the approval entries whose request carries this id, whatever their scope. */
    static List<String> keysOfApproval(com.hazelcast.map.IMap<String, String> approvals, String approvalId) {
        return approvals.entrySet().stream().filter(entry -> {
            try {
                return HazelcastApprovalStore.Codec.decode(entry.getValue()).approvalId()
                        .equals(approvalId);
            } catch (RuntimeException unreadable) {
                return false;
            }
        }).map(java.util.Map.Entry::getKey).toList();
    }

    /** A well-formed creation token, distinct per {@code n}. */
    static String token(int n) {
        return String.format("00000000-0000-0000-0000-%012d", n);
    }

    /** The pending-slot owner of the creation with {@link #token(int)} {@code n} in {@code scope}. */
    static String owner(String scope, int n) {
        return PendingSet.ownerOf(scope, token(n));
    }

    static String uniqueName(String prefix) {
        return prefix + "-" + System.nanoTime();
    }

    static ApprovalRequest request(String id, String scope, Status status) {
        return new ApprovalRequest(id, Kind.TOOL_CALL, "alice", "client", scope, "search", "fp-" + id,
                "PERSON_NAME", "synthetic", "audit", "CASE-1", NOW, NOW.plus(1, ChronoUnit.HOURS), status,
                status == Status.PENDING ? null : "bob", status == Status.PENDING ? null : NOW);
    }
}
