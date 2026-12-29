package io.github.aindriub.dataprism.security;

import io.github.aindriub.dataprism.core.refusal.ClusterLockTimeoutException;
import io.github.aindriub.dataprism.core.refusal.ClusterOperationRefusedException;
import io.github.aindriub.dataprism.oversight.ApprovalRefusedException;
import io.github.aindriub.dataprism.oversight.ApprovalRefusedException.Code;
import io.github.aindriub.dataprism.oversight.ApprovalRequest;
import io.github.aindriub.dataprism.oversight.ApprovalRequest.Kind;
import io.github.aindriub.dataprism.oversight.ApprovalRequest.Status;
import io.github.aindriub.dataprism.oversight.ApprovalStore;
import io.github.aindriub.dataprism.oversight.CallerRateLimiter;
import io.github.aindriub.dataprism.oversight.InMemoryApprovalStore;
import io.github.aindriub.dataprism.oversight.InMemoryCallerRateLimiter;
import io.github.aindriub.dataprism.oversight.InMemoryOversightState;
import io.github.aindriub.dataprism.oversight.OversightState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One admission check for an authenticated, authorised call: pauses, per-caller
 * rate limit, then human approval for high-impact tools. Any
 * {@link RuntimeException} from the backing state refuses the call. A lock that timed out
 * ({@code CLUSTER_LOCK_TIMEOUT}) and a cluster operation the cluster refused
 * ({@code CLUSTER_OPERATION_REFUSED}) are refused with their own codes; every other failure is
 * {@code OVERSIGHT_UNAVAILABLE}.
 */
public class ToolAdmission {

    private static final Logger LOG = LoggerFactory.getLogger(ToolAdmission.class);

    private final AtomicBoolean warned = new AtomicBoolean();
    private final OversightState state;
    private final ApprovalStore approvals;
    private final CallerRateLimiter limiter;
    private final OversightPolicy policy;
    private final Clock clock;

    public ToolAdmission(OversightState state, ApprovalStore approvals, CallerRateLimiter limiter,
                         OversightPolicy policy, Clock clock) {
        this.state = Objects.requireNonNull(state, "state");
        this.approvals = Objects.requireNonNull(approvals, "approvals");
        this.limiter = Objects.requireNonNull(limiter, "limiter");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    private static final ToolAdmission NONE = new ToolAdmission(new InMemoryOversightState(),
            new InMemoryApprovalStore(), new InMemoryCallerRateLimiter(), OversightPolicy.none(),
            Clock.systemUTC());

    /**
     * The no-oversight-configured behaviour: admits every call. Equivalent to the
     * behaviour before admission existed. Every call returns the same instance, which
     * callers may recognise by identity.
     */
    public static ToolAdmission none() {
        return NONE;
    }

    /**
     * As the form with permits, for one. A call for two or more permits does not come through here: a subclass
     * that adds its own refusal overrides the form with permits. Where any class of an object overrides this
     * form without overriding that one in the same class, two or more are refused {@code OVERSIGHT_UNAVAILABLE}.
     */
    public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId,
                                   String bindingFingerprint) {
        return admit(caller, tool, scopeId, bindingFingerprint, 1);
    }

    /**
     * <p>This is the form to override. When {@code permits} is 2 or more and any class between this object and
     * {@code ToolAdmission} overrides the four-argument form without overriding this one in the same class, or
     * cannot be inspected, the call is refused {@code OVERSIGHT_UNAVAILABLE} before anything is used up: that
     * override might not be asked. An override of this form that never calls {@code super} decides for itself.
     *
     * @param permits how much of the caller's limit this call uses, all or none
     * @throws IllegalArgumentException if {@code permits} is zero or negative
     */
    public AdmissionDecision admit(AuthenticatedCaller caller, String tool, String scopeId,
                                   String bindingFingerprint, int permits) {
        if (permits <= 0) {
            throw new IllegalArgumentException("permits must be positive");
        }
        if (permits > 1 && wouldSkipAnOverride()) {
            return AdmissionDecision.refuse("OVERSIGHT_UNAVAILABLE");
        }
        try {
            if (state.allPaused()) {
                return AdmissionDecision.refuse("DATAPRISM_PAUSED");
            }
            if (state.toolPaused(tool)) {
                return AdmissionDecision.refuse("TOOL_PAUSED");
            }
            if (state.scopePaused(scopeId)) {
                return AdmissionDecision.refuse("SCOPE_PAUSED");
            }
            Instant now = clock.instant();
            if (policy.callerRequestLimit().isPresent()
                    && !limiter.tryAcquire(caller.principalId(), policy.callerRequestLimit().getAsInt(),
                    policy.callerWindow(), now, permits)) {
                return AdmissionDecision.refuse("CALLER_RATE_LIMITED");
            }
            if (!policy.approvalRequiredTools().contains(tool)) {
                return AdmissionDecision.admit();
            }
            return approvalStep(caller, tool, scopeId, bindingFingerprint, now);
        } catch (ApprovalRefusedException e) {
            return AdmissionDecision.refuse(e.code() == Code.TOO_MANY_PENDING
                    ? "TOO_MANY_PENDING" : "OVERSIGHT_UNAVAILABLE");
        } catch (ClusterLockTimeoutException e) {
            return AdmissionDecision.refuse(ClusterLockTimeoutException.CODE);
        } catch (ClusterOperationRefusedException e) {
            return AdmissionDecision.refuse(ClusterOperationRefusedException.CODE);
        } catch (RuntimeException e) {
            return AdmissionDecision.refuse("OVERSIGHT_UNAVAILABLE");
        }
    }

    /**
     * Whether some class overrides the short form alone. Any such class counts: an override of the long form
     * below it that calls {@code super}, a generated one too, would not ask the short one.
     */
    private boolean wouldSkipAnOverride() {
        Class<?> shortFormOnly = null;
        try {
            for (Class<?> type = getClass(); type != ToolAdmission.class; type = type.getSuperclass()) {
                if (declaresAdmit(type, AuthenticatedCaller.class, String.class, String.class, String.class)
                        && !declaresAdmit(type, AuthenticatedCaller.class, String.class, String.class, String.class,
                                int.class)) {
                    shortFormOnly = type;
                    break;
                }
            }
        } catch (RuntimeException | LinkageError uninspectable) {
            shortFormOnly = getClass();
        }
        if (shortFormOnly != null && warned.compareAndSet(false, true)) {
            LOG.warn("{} refuses calls for more than one permit as OVERSIGHT_UNAVAILABLE: {} must override "
                    + "admit(AuthenticatedCaller, String, String, String, int), which is asked for every size",
                    getClass().getName(), shortFormOnly.getName());
        }
        return shortFormOnly != null;
    }

    /** A bridge is the compiler's, for a public class below a hidden one: that class declares nothing itself. */
    private static boolean declaresAdmit(Class<?> type, Class<?>... parameters) {
        try {
            return !type.getDeclaredMethod("admit", parameters).isBridge();
        } catch (NoSuchMethodException none) {
            return false;
        }
    }

    private AdmissionDecision approvalStep(AuthenticatedCaller caller, String tool, String scopeId,
                                           String fingerprint, Instant now) {
        Optional<ApprovalRequest> consumed = approvals.consumeApproved(
                Kind.TOOL_CALL, caller.principalId(), scopeId, tool, fingerprint, now);
        if (consumed.isPresent()) {
            ApprovalRequest r = consumed.get();
            return new AdmissionDecision(true, null, r.approvalId(), r.approverPrincipalId());
        }
        Optional<ApprovalRequest> pending = approvals.findPending(
                Kind.TOOL_CALL, caller.principalId(), scopeId, tool, fingerprint, now);
        if (pending.isPresent()) {
            return new AdmissionDecision(false, "APPROVAL_PENDING", pending.get().approvalId(), null);
        }
        ApprovalRequest created = approvals.create(new ApprovalRequest(
                UUID.randomUUID().toString(), Kind.TOOL_CALL, caller.principalId(), caller.clientId(),
                scopeId, tool, fingerprint, null, null, caller.purpose(), caller.caseId(),
                now, now.plus(policy.approvalTtl()), Status.PENDING, null, null), policy.maxPendingPerRequester());
        return new AdmissionDecision(false, "APPROVAL_REQUIRED", created.approvalId(), null);
    }
}
