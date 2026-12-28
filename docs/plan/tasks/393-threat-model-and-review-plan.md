# 393 — Write the threat model and the plan for the in-house security review

**Repo:** .
**Release:** 0.9.0
**Depends on:** 214, 389, 390
**Owns:**
- docs/threat-model.md *(new)*
- docs/plan/security-review-0.9.md *(new; the plan part)*
- docs/plan/roadmap.md *(the four review statements below only)*
- mkdocs.yml *(one `nav` and one `llmstxt` insertion)*
- SECURITY.md *(one link and one sentence)*

## Goal
The owner decided on 2026-12-27 that the project does its own security review. A reviewer who did not write the code needs one page that says what is protected, from whom, and what is not. Today the threat model is spread over `docs/pack.md` section 86, `docs/design-review.md` and two internal design documents, one of which describes proposals. Write the page and the review plan, and make every document say plainly what kind of review this is.

## Context
Line numbers are at 1ca392c2.
- `docs/plan/design/sealed-links.md` sections 1 and 2: assets, actors, threats and residual risk of links. It is new cryptography in a privacy path, and the first thing to review.
- `docs/plan/design/cluster-security.md` section 0, and `docs/multiple-instances.md` for what is and is not sealed in 1.0.
- `docs/plan/DECISIONS.md`, accepted residuals. `docs/audit.md`, what the trail does not prove. `docs/data-protection.md` (214).
- `SECURITY.md` says that published weaknesses are not vulnerability reports. The page has to list them.
- "External review" in `PLAN.md` and `HISTORY.md`, and in `docs/workflow.md`, is the name of the second review of a pull request. It is not this review. Leave those records as they are.

## Who decided what
- **Owner, 2026-12-27:** the review is in-house, and no document calls it external or independent.
- A pilot run by the owner does not show that anyone else has adopted the project, and no page suggests that.
- **OD-393-1 (coordinator, 2026-12-27):** the review runs before the soak and before 0.9.0, because it needs no booking and a finding can still change the surface. Decided, chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.

## New wording for `docs/plan/roadmap.md`
| Where | Now | Becomes |
|---|---|---|
| "What 1.0 means", supply chain | "plus an external security review with its findings closed" | "plus an in-house security review, by reviewers who did not write the code, with its findings closed. No outside party has reviewed Data Prism, and the documentation says so" |
| 0.9 readiness | "External security review." | "In-house security review." |
| Risks, sealed links | "reviewed externally in 0.9" | "reviewed in-house in 0.9, by reviewers who did not write it; no outside cryptographer has seen it" |
| "What 1.0 means", pilot | "At least one pilot deployment." | "At least one pilot deployment, which the owner may run." |

## Acceptance
- [ ] AC1 `docs/threat-model.md` has: the assets; the actors, a prompt-injected agent and an operator among them; the trust boundaries with a diagram; each threat with its control and a source line; the residual risks; what is out of scope.
- [ ] AC2 Each control names code on `main` and the test that holds it. A threat without a test is marked so.
- [ ] AC3 It covers T1 to T10 of `docs/pack.md` section 86, says which still apply, and adds links, paging, batch and bulk, per-source grants and the cluster.
- [ ] AC4 It says that the output is pseudonymised and still personal data, and never "anonymous" or "secure".
- [ ] AC5 The plan has the areas in order of weight: link sealing and its key derivation; the scrub and validate path; authorisation and scope binding; the audit chain; cluster sealing; the supply chain. For each it names the files, the claims to attack, the tests to run and the known weaknesses.
- [ ] AC6 The plan states the rules of 399 and the form of a finding.
- [ ] AC7 The threat model and `SECURITY.md` say that the project reviews itself and that no outside party has reviewed it. No page calls the review external, independent, an audit or a certification.
- [ ] AC8 The roadmap has the four new wordings, and the decision has a line for `DECISIONS.md` in the Outcome.
- [ ] AC9 No file names an employer, a customer or a person.
- [ ] AC10 `mkdocs build --strict` and the `check_*.py` checks pass.

## Checks
- `claims` read — AC1 to AC9
  how: a reviewer opens each cited source line and test.
- `wording` command — AC7
  run: `! rg -n -i '(external|independent|third.party)[a-z -]{0,20}(security )?(review|audit)' README.md SECURITY.md docs --glob '*.md' --glob '!docs/plan/**' --glob '!docs/pack.md' --glob '!docs/workflow.md'`
- `site` command — AC10
  run: `DP_REQUIRE_NO_STUBS=true mkdocs build --strict`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- The review itself: 399.
- Fixing what the writing turns up. File it.
