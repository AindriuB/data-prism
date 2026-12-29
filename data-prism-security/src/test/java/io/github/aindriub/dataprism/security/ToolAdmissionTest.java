package io.github.aindriub.dataprism.security;

import io.github.aindriub.dataprism.core.refusal.ClusterLockTimeoutException;
import io.github.aindriub.dataprism.core.refusal.ClusterOperationRefusedException;
import io.github.aindriub.dataprism.oversight.ApprovalRefusedException;
import io.github.aindriub.dataprism.oversight.ApprovalStore;
import io.github.aindriub.dataprism.oversight.CallerRateLimiter;
import io.github.aindriub.dataprism.oversight.InMemoryApprovalStore;
import io.github.aindriub.dataprism.oversight.InMemoryCallerRateLimiter;
import io.github.aindriub.dataprism.oversight.InMemoryOversightState;
import io.github.aindriub.dataprism.oversight.OversightState;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolAdmissionTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC);
    private static final AuthenticatedCaller CALLER = new AuthenticatedCaller(
            "alice", "client", Set.of(), "purpose", "case-1", null);

    private final OversightState state = new InMemoryOversightState();
    private final ApprovalStore approvals = new InMemoryApprovalStore();
    private final CallerRateLimiter limiter = new InMemoryCallerRateLimiter();

    private ToolAdmission admission(OversightPolicy policy) {
        return new ToolAdmission(state, approvals, limiter, policy, CLOCK);
    }

    private static OversightPolicy limited(int limit) {
        return new OversightPolicy(Set.of(), OptionalInt.of(limit), Duration.ofMinutes(1), Duration.ofHours(1));
    }

    private static OversightPolicy approval() {
        return new OversightPolicy(Set.of("risky"), OptionalInt.empty(), Duration.ofMinutes(1),
                Duration.ofHours(1));
    }

    @Test
    void admitsWhenNothingApplies() {
        AdmissionDecision d = admission(OversightPolicy.none()).admit(CALLER, "t", "s", "f");
        assertTrue(d.admitted());
        assertNull(d.code());
    }

    @Test
    void globalPause() {
        state.pauseAll();
        assertEquals("DATAPRISM_PAUSED", admission(OversightPolicy.none()).admit(CALLER, "t", "s", "f").code());
    }

    @Test
    void toolPause() {
        state.pauseTool("t");
        assertEquals("TOOL_PAUSED", admission(OversightPolicy.none()).admit(CALLER, "t", "s", "f").code());
    }

    @Test
    void scopePause() {
        state.pauseScope("s");
        assertEquals("SCOPE_PAUSED", admission(OversightPolicy.none()).admit(CALLER, "t", "s", "f").code());
    }

    @Test
    void callerRateLimit() {
        ToolAdmission a = admission(limited(1));
        assertTrue(a.admit(CALLER, "t", "s", "f").admitted());
        assertEquals("CALLER_RATE_LIMITED", a.admit(CALLER, "t", "s", "f").code());
    }

    @Test
    void pauseWinsOverRateLimitAndDoesNotAdvanceCounter() {
        ToolAdmission a = admission(limited(1));
        state.pauseTool("t");
        assertEquals("TOOL_PAUSED", a.admit(CALLER, "t", "s", "f").code());
        assertEquals("TOOL_PAUSED", a.admit(CALLER, "t", "s", "f").code());
        state.resumeTool("t");
        assertTrue(a.admit(CALLER, "t", "s", "f").admitted());
    }

    @Test
    void approvalRequiredThenPendingWithoutDuplicate() {
        ToolAdmission a = admission(approval());
        AdmissionDecision first = a.admit(CALLER, "risky", "s", "f");
        assertEquals("APPROVAL_REQUIRED", first.code());
        assertFalse(first.admitted());
        AdmissionDecision second = a.admit(CALLER, "risky", "s", "f");
        assertEquals("APPROVAL_PENDING", second.code());
        assertEquals(first.approvalId(), second.approvalId());
        assertEquals(1, approvals.pending(CLOCK.instant()).size());
    }

    private static OversightPolicy capped(int max) {
        return new OversightPolicy(Set.of("risky"), OptionalInt.empty(), Duration.ofMinutes(1),
                Duration.ofHours(1), max);
    }

    @Test
    void aRequesterOverTheCapIsRefusedTooManyPendingAndNothingIsCreated() {
        ToolAdmission a = admission(capped(2));
        assertEquals("APPROVAL_REQUIRED", a.admit(CALLER, "risky", "s", "f1").code());
        assertEquals("APPROVAL_REQUIRED", a.admit(CALLER, "risky", "s", "f2").code());

        AdmissionDecision over = a.admit(CALLER, "risky", "s", "f3");

        assertFalse(over.admitted());
        assertEquals("TOO_MANY_PENDING", over.code());
        assertNull(over.approvalId());
        assertEquals(2, approvals.pending(CLOCK.instant()).size());
    }

    @Test
    void aMatchingRetryAtTheCapIsStillApprovalPending() {
        ToolAdmission a = admission(capped(1));
        String id = a.admit(CALLER, "risky", "s", "f1").approvalId();

        AdmissionDecision retry = a.admit(CALLER, "risky", "s", "f1");

        assertEquals("APPROVAL_PENDING", retry.code());
        assertEquals(id, retry.approvalId());
    }

    @Test
    void anotherCallerIsNotAffectedByTheCap() {
        ToolAdmission a = admission(capped(1));
        a.admit(CALLER, "risky", "s", "f1");
        AuthenticatedCaller bob = new AuthenticatedCaller("bob", "client", Set.of(), "purpose", "case-1", null);

        assertEquals("APPROVAL_REQUIRED", a.admit(bob, "risky", "s", "f1").code());
    }

    @Test
    void anyOtherStoreFailureOnCreateIsStillOversightUnavailable() {
        ApprovalStore failingCreate = (ApprovalStore) Proxy.newProxyInstance(
                ApprovalStore.class.getClassLoader(), new Class<?>[] {ApprovalStore.class}, (p, m, args) -> {
                    if (m.getName().equals("create")) {
                        throw new ApprovalRefusedException(ApprovalRefusedException.Code.NOT_PENDING);
                    }
                    try {
                        return m.invoke(approvals, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        ToolAdmission a = new ToolAdmission(state, failingCreate, limiter, approval(), CLOCK);

        assertEquals("OVERSIGHT_UNAVAILABLE", a.admit(CALLER, "risky", "s", "f").code());
    }

    @Test
    void approvedCallIsAdmittedOnceAndBoundToFingerprint() {
        ToolAdmission a = admission(approval());
        String id = a.admit(CALLER, "risky", "s", "f").approvalId();
        approvals.approve(id, "bob", CLOCK.instant());

        AdmissionDecision other = a.admit(CALLER, "risky", "s", "other");
        assertFalse(other.admitted());
        assertNotEquals(id, other.approvalId());

        AdmissionDecision ok = a.admit(CALLER, "risky", "s", "f");
        assertTrue(ok.admitted());
        assertEquals(id, ok.approvalId());
        assertEquals("bob", ok.approverPrincipalId());
        assertEquals("APPROVAL_REQUIRED", a.admit(CALLER, "risky", "s", "f").code());
    }

    @Test
    void stateFailureRefuses() {
        OversightState broken = proxy(OversightState.class);
        ToolAdmission a = new ToolAdmission(broken, approvals, limiter, OversightPolicy.none(), CLOCK);
        assertEquals("OVERSIGHT_UNAVAILABLE", a.admit(CALLER, "t", "s", "f").code());
    }

    @Test
    void approvalStoreFailureRefuses() {
        ApprovalStore broken = proxy(ApprovalStore.class);
        ToolAdmission a = new ToolAdmission(state, broken, limiter, approval(), CLOCK);
        AdmissionDecision d = a.admit(CALLER, "risky", "s", "f");
        assertFalse(d.admitted());
        assertEquals("OVERSIGHT_UNAVAILABLE", d.code());
    }

    @Test
    void rateLimiterFailureRefuses() {
        CallerRateLimiter broken = proxy(CallerRateLimiter.class);
        ToolAdmission a = new ToolAdmission(state, approvals, broken, limited(5), CLOCK);
        assertEquals("OVERSIGHT_UNAVAILABLE", a.admit(CALLER, "t", "s", "f").code());
    }

    @SuppressWarnings("unchecked")
    private static <T> T throwing(Class<T> type, RuntimeException failure) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (p, m, args) -> {
            throw failure;
        });
    }

    @Test
    void aLockTimeoutInTheApprovalStoreRefusesWithItsOwnCode() {
        ApprovalStore held = throwing(ApprovalStore.class, new ClusterLockTimeoutException());
        AdmissionDecision d = new ToolAdmission(state, held, limiter, approval(), CLOCK)
                .admit(CALLER, "risky", "s", "f");
        assertFalse(d.admitted());
        assertEquals("CLUSTER_LOCK_TIMEOUT", d.code());
    }

    @Test
    void aLockTimeoutInTheRateLimiterRefusesWithItsOwnCode() {
        CallerRateLimiter held = throwing(CallerRateLimiter.class, new ClusterLockTimeoutException());
        assertEquals("CLUSTER_LOCK_TIMEOUT",
                new ToolAdmission(state, approvals, held, limited(5), CLOCK).admit(CALLER, "t", "s", "f").code());
    }

    @Test
    void aClusterExceptionThatIsNotATimeoutIsStillOversightUnavailable() {
        ApprovalStore down = throwing(ApprovalStore.class, new IllegalStateException("split brain"));
        assertEquals("OVERSIGHT_UNAVAILABLE", new ToolAdmission(state, down, limiter, approval(), CLOCK)
                .admit(CALLER, "risky", "s", "f").code());
    }

    /** An in-memory store that throws {@code failure} from the one named method only. */
    private static ApprovalStore storeThrowingOn(String method, RuntimeException failure) {
        ApprovalStore real = new InMemoryApprovalStore();
        return (ApprovalStore) Proxy.newProxyInstance(ApprovalStore.class.getClassLoader(),
                new Class<?>[] {ApprovalStore.class}, (p, m, args) -> {
                    if (m.getName().equals(method)) {
                        throw failure;
                    }
                    try {
                        return m.invoke(real, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    @Test
    void aRefusedClusterOperationInEachApprovalStoreCallRefusesWithItsOwnCode() {
        for (String method : new String[] {"create", "findPending", "consumeApproved"}) {
            ApprovalStore refused = storeThrowingOn(method, new ClusterOperationRefusedException(
                    new IllegalArgumentException("sentinel-key-x-1")));
            AdmissionDecision d = new ToolAdmission(state, refused, limiter, approval(), CLOCK)
                    .admit(CALLER, "risky", "s", "f");
            assertFalse(d.admitted(), method);
            assertEquals("CLUSTER_OPERATION_REFUSED", d.code(), method);
        }
    }

    @Test
    void aRefusedClusterOperationInTheRateLimiterRefusesWithItsOwnCode() {
        CallerRateLimiter refused = throwing(CallerRateLimiter.class, new ClusterOperationRefusedException(null));
        AdmissionDecision d = new ToolAdmission(state, approvals, refused, limited(5), CLOCK)
                .admit(CALLER, "t", "s", "f");
        assertFalse(d.admitted());
        assertEquals("CLUSTER_OPERATION_REFUSED", d.code());
    }

    // ---- a subclass that overrides only the form without permits (OD-344-1) ----

    /** Counts what reaches the limiter, so that "nothing was used up" can be seen. */
    private final java.util.List<Integer> charged = new java.util.ArrayList<>();
    private final CallerRateLimiter recording = new CallerRateLimiter() {
        @Override
        public boolean tryAcquire(String principal, int limit, Duration window, Instant now) {
            return tryAcquire(principal, limit, window, now, 1);
        }

        @Override
        public boolean tryAcquire(String principal, int limit, Duration window, Instant now, int permits) {
            charged.add(permits);
            return true;
        }
    };

    private static OversightPolicy everyCheck() {
        return new OversightPolicy(Set.of("risky"), OptionalInt.of(100), Duration.ofMinutes(1), Duration.ofHours(1));
    }

    /** Overrides the short form only. */
    static class ShortOnly extends ToolAdmission {
        final java.util.List<String> asked = new java.util.ArrayList<>();

        ShortOnly(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter, everyCheck(), CLOCK);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding) {
            asked.add("short");
            return AdmissionDecision.refuse("OWN_SHORT");
        }
    }

    /** Overrides the long form only. */
    static class LongOnly extends ToolAdmission {
        final java.util.List<String> asked = new java.util.ArrayList<>();

        LongOnly(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter, everyCheck(), CLOCK);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding,
                                       int permits) {
            asked.add("long " + permits);
            return AdmissionDecision.refuse("OWN_LONG");
        }
    }

    static class Both extends LongOnly {
        Both(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding) {
            asked.add("short");
            return AdmissionDecision.refuse("OWN_SHORT");
        }
    }

    /** Both forms of its own, the long one handing on to the base class. */
    static class BothCallingSuper extends ToolAdmission {
        BothCallingSuper(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter, everyCheck(), CLOCK);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding) {
            return super.admit(caller, tool, scopeId, binding);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding,
                                       int permits) {
            return super.admit(caller, tool, scopeId, binding, permits);
        }
    }

    static class ShortBelowBoth extends BothCallingSuper {
        ShortBelowBoth(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding) {
            return AdmissionDecision.refuse("OWN_SHORT");
        }
    }

    /** A grandchild that adds nothing inherits the problem. */
    static final class ChildOfShortOnly extends ShortOnly {
        ChildOfShortOnly(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter);
        }
    }

    static final class LongBelowShort extends ShortOnly {
        LongBelowShort(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding,
                                       int permits) {
            return AdmissionDecision.refuse("OWN_LONG");
        }
    }

    static final class LongCallingSuperBelowShort extends ShortOnly {
        LongCallingSuperBelowShort(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding,
                                       int permits) {
            return super.admit(caller, tool, scopeId, binding, permits);
        }
    }

    static final class BothCallingSuperBelowShort extends ShortOnly {
        BothCallingSuperBelowShort(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding) {
            return super.admit(caller, tool, scopeId, binding);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding,
                                       int permits) {
            return super.admit(caller, tool, scopeId, binding, permits);
        }
    }

    // A public class below a hidden one gets a compiler-made bridge for what it inherits: it declares nothing.
    private static class HiddenLongOnly extends ToolAdmission {
        HiddenLongOnly(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter, everyCheck(), CLOCK);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding,
                                       int permits) {
            return super.admit(caller, tool, scopeId, binding, permits);
        }
    }

    public static final class OpenShortBelowHiddenLong extends HiddenLongOnly {
        OpenShortBelowHiddenLong(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding) {
            return AdmissionDecision.refuse("OWN_SHORT");
        }
    }

    private static class HiddenShortOnly extends ShortOnly {
        HiddenShortOnly(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding) {
            return AdmissionDecision.refuse("OWN_SHORT");
        }
    }

    public static final class OpenBelowHiddenShort extends HiddenShortOnly {
        OpenBelowHiddenShort(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter);
        }
    }

    public static final class OpenLongBelowHiddenShort extends HiddenShortOnly {
        OpenLongBelowHiddenShort(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter) {
            super(state, approvals, limiter);
        }

        @Override
        public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding,
                                       int permits) {
            return super.admit(caller, tool, scopeId, binding, permits);
        }
    }

    private void assertRefusedUntouched(ToolAdmission admission, String where) {
        for (int permits : new int[] {2, 100}) {
            AdmissionDecision decision = admission.admit(CALLER, "risky", "s", "f", permits);
            assertFalse(decision.admitted(), where);
            assertEquals("OVERSIGHT_UNAVAILABLE", decision.code(), where);
            assertNull(decision.approvalId(), where);
        }
        assertEquals(java.util.List.of(), charged, where);
        assertEquals(java.util.List.of(), approvals.pending(CLOCK.instant()), where);
    }

    @Test
    void aSubclassOfOnlyTheShortFormRefusesSeveralPermitsAndUsesNothingUp() {
        ShortOnly admission = new ShortOnly(state, approvals, recording);

        assertRefusedUntouched(admission, "short only");

        assertEquals(java.util.List.of(), admission.asked);
    }

    @Test
    void thatRefusalComesBeforeThePauses() {
        state.pauseAll();

        assertRefusedUntouched(new ShortOnly(state, approvals, recording), "paused");
    }

    @Test
    void aCallWithOnePermitIsAsBefore() {
        ShortOnly admission = new ShortOnly(state, approvals, recording);

        assertEquals("OWN_SHORT", admission.admit(CALLER, "risky", "s", "f").code());
        assertEquals("APPROVAL_REQUIRED", admission.admit(CALLER, "risky", "s", "f", 1).code());
        assertEquals(java.util.List.of(1), charged);
    }

    @Test
    void aSubclassOfTheLongFormIsAskedForBothSizes() {
        LongOnly admission = new LongOnly(state, approvals, recording);

        assertEquals("OWN_LONG", admission.admit(CALLER, "t", "s", "f").code());
        assertEquals("OWN_LONG", admission.admit(CALLER, "t", "s", "f", 2).code());
        assertEquals(java.util.List.of("long 1", "long 2"), admission.asked);
    }

    @Test
    void aSubclassOfBothFormsIsAskedForBothSizes() {
        Both admission = new Both(state, approvals, recording);

        assertEquals("OWN_SHORT", admission.admit(CALLER, "t", "s", "f").code());
        assertEquals("OWN_LONG", admission.admit(CALLER, "t", "s", "f", 2).code());
        assertEquals(java.util.List.of("short", "long 2"), admission.asked);
    }

    @Test
    void bothFormsHandingOnToTheBaseClassAreChecked() {
        BothCallingSuper admission = new BothCallingSuper(state, approvals, recording);

        assertEquals("APPROVAL_REQUIRED", admission.admit(CALLER, "risky", "s", "f", 2).code());
        assertEquals(java.util.List.of(2), charged);
    }

    @Test
    void theShortFormOverriddenBelowTheLongOneRefusesSeveralPermits() {
        assertRefusedUntouched(new ShortBelowBoth(state, approvals, recording), "below both");
        assertRefusedUntouched(new OpenShortBelowHiddenLong(state, approvals, recording), "below hidden long");
    }

    @Test
    void theShortFormInheritedFromAParentStillRefusesSeveralPermits() {
        assertRefusedUntouched(new ChildOfShortOnly(state, approvals, recording), "child");
        assertRefusedUntouched(new OpenBelowHiddenShort(state, approvals, recording), "below hidden short");
    }

    @Test
    void theLongFormOverriddenBelowTheShortOneIsAsked() {
        LongBelowShort admission = new LongBelowShort(state, approvals, recording);

        assertEquals("OWN_LONG", admission.admit(CALLER, "t", "s", "f", 2).code());
    }

    @Test
    void aLongFormHandingOnBelowAShortOnlyParentRefusesSeveralPermits() {
        LongCallingSuperBelowShort admission = new LongCallingSuperBelowShort(state, approvals, recording);

        assertRefusedUntouched(admission, "long below short only");

        assertEquals("OWN_SHORT", admission.admit(CALLER, "risky", "s", "f").code());
        assertEquals(java.util.List.of("short"), admission.asked);
    }

    // Also the shape of a generated subclass of the short-only class.
    @Test
    void bothFormsHandingOnBelowAShortOnlyParentRefuseSeveralPermits() {
        BothCallingSuperBelowShort admission = new BothCallingSuperBelowShort(state, approvals, recording);

        assertRefusedUntouched(admission, "both below short only");

        assertEquals("OWN_SHORT", admission.admit(CALLER, "risky", "s", "f").code());
        assertEquals(java.util.List.of("short"), admission.asked);
    }

    // The public class has a compiler-made bridge for the short form, and the hidden parent is the one to refuse for.
    @Test
    void aShortOnlyParentThatIsHiddenRefusesBelowALongFormHandingOn() throws Exception {
        assertTrue(OpenLongBelowHiddenShort.class.getDeclaredMethod("admit", AuthenticatedCaller.class,
                String.class, String.class, String.class).isBridge());
        OpenLongBelowHiddenShort admission = new OpenLongBelowHiddenShort(state, approvals, recording);

        assertRefusedUntouched(admission, "long below hidden short only");

        assertEquals("OWN_SHORT", admission.admit(CALLER, "risky", "s", "f").code());
    }

    @Test
    void theRefusalHoldsWhenTheAdmissionIsReachedThroughAnother() {
        ShortOnly target = new ShortOnly(state, approvals, recording);
        ToolAdmission front = new ToolAdmission(state, approvals, recording, everyCheck(), CLOCK) {
            @Override
            public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding) {
                return target.admit(caller, tool, scopeId, binding);
            }

            @Override
            public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId, String binding,
                                           int permits) {
                return target.admit(caller, tool, scopeId, binding, permits);
            }
        };

        assertRefusedUntouched(front, "behind another");
    }

    /** Has a method whose return type its class loader will not give, so its methods cannot be listed. */
    public static final class Uninspectable extends ToolAdmission {
        public Uninspectable(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter,
                             OversightPolicy policy, Clock clock) {
            super(state, approvals, limiter, policy, clock);
        }

        public Absent absent() {
            return null;
        }
    }

    public static final class Absent {
    }

    @Test
    void anAdmissionWhoseClassCannotBeInspectedRefusesSeveralPermits() throws Exception {
        String name = Uninspectable.class.getName();
        ClassLoader loader = new ClassLoader(ToolAdmissionTest.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String requested, boolean resolve) throws ClassNotFoundException {
                if (requested.equals(Absent.class.getName())) {
                    throw new ClassNotFoundException(requested);
                }
                if (!requested.equals(name)) {
                    return super.loadClass(requested, resolve);
                }
                Class<?> loaded = findLoadedClass(requested);
                if (loaded != null) {
                    return loaded;
                }
                try (java.io.InputStream in = getParent().getResourceAsStream(
                        requested.replace('.', '/') + ".class")) {
                    byte[] bytes = in.readAllBytes();
                    return defineClass(requested, bytes, 0, bytes.length);
                } catch (java.io.IOException e) {
                    throw new ClassNotFoundException(requested, e);
                }
            }
        };
        ToolAdmission admission = (ToolAdmission) loader.loadClass(name)
                .getConstructor(OversightState.class, ApprovalStore.class, CallerRateLimiter.class,
                        OversightPolicy.class, Clock.class)
                .newInstance(state, approvals, recording, everyCheck(), CLOCK);
        // The fixture really is one that cannot be inspected.
        assertThrows(NoClassDefFoundError.class, () -> admission.getClass().getDeclaredMethods());

        assertRefusedUntouched(admission, "uninspectable");
        assertEquals("APPROVAL_REQUIRED", admission.admit(CALLER, "risky", "s", "f", 1).code());
    }

    @Test
    void severalPermitsAreChargedTogetherOrNotAtAll() {
        ToolAdmission a = admission(limited(16));
        assertTrue(a.admit(CALLER, "t", "s", "f", 10).admitted());
        assertEquals("CALLER_RATE_LIMITED", a.admit(CALLER, "t", "s", "f", 7).code());
        assertTrue(a.admit(CALLER, "t", "s", "f", 6).admitted());
        assertEquals("CALLER_RATE_LIMITED", a.admit(CALLER, "t", "s", "f").code());
    }

    @Test
    void theFormWithoutPermitsChargesOne() {
        ToolAdmission a = admission(limited(2));
        assertTrue(a.admit(CALLER, "t", "s", "f").admitted());
        assertEquals("CALLER_RATE_LIMITED", a.admit(CALLER, "t", "s", "f", 2).code());
        assertTrue(a.admit(CALLER, "t", "s", "f", 1).admitted());
    }

    @Test
    void permitsGoThroughThePausesAndTheApprovalStep() {
        ToolAdmission a = admission(new OversightPolicy(Set.of("risky"), OptionalInt.of(4), Duration.ofMinutes(1),
                Duration.ofHours(1)));
        state.pauseScope("s");
        assertEquals("SCOPE_PAUSED", a.admit(CALLER, "risky", "s", "f", 4).code());
        state.resumeScope("s");
        assertEquals("APPROVAL_REQUIRED", a.admit(CALLER, "risky", "s", "f", 4).code());
        assertEquals("CALLER_RATE_LIMITED", a.admit(CALLER, "risky", "s", "f", 1).code());
    }

    @Test
    void withNoCallerLimitAnyPositiveNumberIsAdmitted() {
        ToolAdmission a = admission(OversightPolicy.none());
        assertTrue(a.admit(CALLER, "t", "s", "f", Integer.MAX_VALUE).admitted());
        assertTrue(a.admit(CALLER, "t", "s", "f", Integer.MAX_VALUE).admitted());
    }

    @Test
    void zeroOrFewerPermitsThrowWithOrWithoutALimit() {
        for (OversightPolicy policy : new OversightPolicy[] {OversightPolicy.none(), limited(5)}) {
            ToolAdmission a = admission(policy);
            assertThrows(IllegalArgumentException.class, () -> a.admit(CALLER, "t", "s", "f", 0));
            assertThrows(IllegalArgumentException.class, () -> a.admit(CALLER, "t", "s", "f", -1));
        }
    }

    @Test
    void noneAdmitsEverything() {
        assertTrue(ToolAdmission.none().admit(CALLER, "t", "s", "f").admitted());
    }

    @Test
    void noneIsOneSharedInstance() {
        assertSame(ToolAdmission.none(), ToolAdmission.none());
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (p, m, args) -> {
            throw new IllegalStateException("down");
        });
    }
}
