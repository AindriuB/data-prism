# 399 — Review the security of 0.9 in-house

**Repo:** .
**Release:** 0.9.0
**Depends on:** 393
**Owns:**
- docs/plan/security-review-0.9.md *(created by 393; the result part)*

## Goal
Attack the finished code against the claims of `docs/threat-model.md`, by reviewers who did not write it, before it is measured and released. This is the review that the roadmap makes a condition for 1.0.0.

## Context
Line numbers are at 1ca392c2.
- It runs before 392, so that a fix does not make twelve hours of soak worthless. It runs after 389 and 390, so that it sees the surface and the versions that ship.
- An in-house reviewer who can break the surface now saves a breaking change later.
- **Limits, to be written into the result.** The code was written with AI agents, and the reviewers are agents of the same kind with a fresh context, with the owner reading the result. They can share blind spots with the author. No outside party has looked. The result does not say otherwise.

## OD-399-1 (decided, coordinator, 2026-12-27): who reviews
Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.
The reviewers are agents that did not write the code, two for each of the two heaviest areas. Whether the result is accepted is not decided here: that stays with the owner (AC9).

## Rules
- One reviewer for each area of the plan. A reviewer has not written or reviewed a task in that area, and gets the threat model, the plan and the code. It does not get the author's reasoning, the briefs' Outcomes or earlier review results.
- The two heaviest areas, link sealing and the scrub and validate path, get two reviewers each, who do not see each other's work.
- A reviewer changes no code on a branch. It proves a finding with a failing test or a probe in a scratch copy.
- A finding has: the claim it breaks, the input, the effect, the severity, the evidence. "Looks risky" without an input is a question and not a finding.

## Acceptance
- [ ] AC1 Every claim in the plan has a verdict: held, with what was tried; broken, with the finding; or not tested, with the reason.
- [ ] AC2 For link sealing the reviewers recomputed the published test vectors with code of their own. They tried a changed byte in every field, reuse across scope, caller, target and tool, nonce reuse, and a retired key.
- [ ] AC3 For the scrub path they tried to get a planted raw value into a result, a log line, an exception and an audit entry, through each tool and each source route.
- [ ] AC4 For authorisation they tried each tool with a missing capability, a source that is not granted, another case and arguments that name a scope.
- [ ] AC5 A second reviewer reproduced each finding of P1 or P2, or rejected it with a reason.
- [ ] AC6 Every P1 and P2 has a task, is fixed, and was checked again by the reviewer who found it. No fix was reviewed only by its author.
- [ ] AC7 Each P3 is fixed or in `PLAN.md`. Each accepted risk is in the threat model, with the owner's decision.
- [ ] AC8 The result names the commit, the dates, the areas, the number of reviewers and the limits above. It holds no exploit for a finding that is still open. An open P1 or P2 goes into a private advisory and not into the repository.
- [ ] AC9 The owner has read the result and accepted it.

## Checks
- `result` read — AC1 to AC8
  how: someone who was not one of the reviewers compares the result with the plan and the evidence.
- `accepted` read — AC9
  how: the owner's message, by id.

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Load and faults: 392. A hostile cluster member: 397.
- Publishing any advisory, which needs the owner's yes.
