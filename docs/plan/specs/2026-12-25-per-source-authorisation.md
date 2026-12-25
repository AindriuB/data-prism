# Per-source authorisation by role (0.9)

Status: approved by the owner on 2026-12-25, with option (a) for OD-SA-1.

A role in the security policy names the sources it may use, by pattern. A source
that no pattern grants is denied. This implements D-RM-11 (a) and fills the first
row of `design/contract-register.md` section 6.5. It must land before 0.9.0,
because the surface freezes there.

Already decided and not reopened: unmatched sources are denied (D-RM-11 (a)); a
source the caller may not use is hidden (catalog OD-C4 (a)); allow-all ends with
0.8, and "allow all until some role declares patterns" was rejected (catalog
OD-C5).

## 1. The gap today

`SourceVisibility` is the one predicate every tool uses, and only `allowAll()`
exists. It receives an `InvestigationContext`, which carries the union of the
caller's capabilities and no roles (`InvestigationContext.java:23-24`,
`ScopeResolver.java:105-106`). So a predicate alone cannot apply a role's
patterns: the grant has to be computed when the call is authorised and carried in
the context.

## 2. Configuration

```yaml
dataprism:
  security-policy:
    roles:
      investigator: [GET_ENTITY_CONTEXT, LIST_SOURCES]
      auditor: [LIST_SOURCES]
    role-sources:
      investigator: ["orders", "crm-*"]
      auditor: ["*"]
```

`role-sources` is a new sibling map, with the same key in `SecurityPolicy.fromYaml`.
`roles` keeps its form, its type and its environment-variable names.
`SecurityPolicy` gains a third component and loses the two-argument constructor,
so plain Java stops compiling rather than changing behaviour.

A pattern has one of three forms:

| Form | Matches |
|---|---|
| a source name, `[a-z][a-z0-9-]{0,63}` | that source |
| a prefix in the same grammar plus one trailing `*` | every name that starts with the prefix; `crm*` matches `crm` and `crm-eu`, `crm-*` does not match `crm` |
| `*` | every source |

Matching is case-sensitive, with no trimming, regex or negation. The docs say that
`"*"` needs quotes in YAML, and that a source added later is granted if an
existing pattern matches it.

Rejected: `roles.<role>` as either a list or an object, because it changes a pinned
type; a `grants` list, because nothing needs that expressiveness and indexed
environment variables are hard to operate.

## 3. Combining roles (OD-SA-1: (a), owner, 2026-12-25)

A caller may use source S through a tool only if **one** role the caller holds
grants both the tool's capability and a pattern that matches S.

The simple alternative joins all capabilities and, separately, all sources. Then a
caller with role A (`GET_ENTITY_CONTEXT` on `public-*`) and role B (`LIST_SOURCES`
on `hr-*`) could read `hr-*` records, which neither role allows.

- **(a) Pair them within one role (recommended).** Cost: a deployment cannot split
  "which tools" and "which sources" into two roles.
- **(b) Join both sets.** Cost: the escalation above, growing with each role.
- Relaxing (a) later widens access; tightening (b) later breaks deployments.

`EXPOSE_SOURCE_NAMES` is not a tool. It stays a property of the caller from any
role, and still needs the real-names scope setting (D-RM-10). Consequence, to be
documented: a caller with that flag from one role sees real names for sources
granted by another. It names only sources the caller may already use.

## 4. Where it is enforced

1. `AuthorizationService.authorize` knows the required capability. It collects the
   patterns of the held roles that grant it and puts them on
   `AuthorizationDecision` as a `SourceGrant` (new, in core's model package).
2. `ScopeResolver` copies the grant into a new `InvestigationContext` component.
   `capabilities` stays the union. The constructor without a grant is removed. A
   context whose grant is empty permits no source.
3. `SourceLabels.forRequest`, the one place that evaluates the predicate, requires
   the grant **and** `SourceVisibility.permitted`. `allowAll()` therefore means "no
   further narrowing", and no predicate can widen a grant.

Every tool already goes through that place: `get_entity_context` (targeted or not),
`compare_entity_sources`, `list_sources`, `describe_source`, `follow`, link issue
and page links. `follow` checks its target again under its own capability, so a link
issued before a policy change stops working.

The grant is always that of the tool being called, so two tools can show a caller
different sources when different roles grant them. This replaces the rule in
`design/catalog.md` (lines 215 and 534) that every source named anywhere is one
`list_sources` would list. That design is amended in the same change. Links use the
grant of the tool that issues them. If `follow` has a narrower one, the link is
refused as `LINK_INVALID`, which fails closed, and the docs say so. The origin of an
old link is not checked again: only the target is read, and the origin's value was
disclosed while it was permitted.

An application `SourceVisibility` bean is ignored without a message today. It is
refused at startup with `FORBIDDEN_PRIVACY_OVERRIDE`. Accepting one later, able
only to narrow, would be compatible.

Outside the predicate, and documented as such: what a key resolver queries (it runs
only after the target is permitted), metric tags, which carry real source names for
operators, and `ContextOrchestrator.describe`, which authorises nothing.

The planned tools follow the same rule. `get_entity_contexts` uses the grant of
`GET_ENTITY_CONTEXTS` for every item. `follow_bulk` checks each target under
`FOLLOW_BULK` and counts a failure in `invalidLinks`. A collection page link checks
its target before the read. `describe_entity_model` is built from permitted sources
only.

## 5. Startup

Upgrading a 0.8 policy unchanged must fail loudly, not answer empty.

| Condition | Result |
|---|---|
| a role with a tool capability has no pattern, or an empty list; includes a policy with no `role-sources` | `MISSING_ROLE_SOURCES`; the message names the role and says that `"*"` keeps the 0.8 behaviour |
| `role-sources` names a role that `roles` does not have, or one that holds only `EXPOSE_SOURCE_NAMES` | `INVALID_SOURCE_ROLE` |
| a pattern outside the grammar | `INVALID_SOURCE_PATTERN` |
| a full source name that is not registered | `UNKNOWN_SOURCE_PATTERN` |
| a prefix pattern that matches no registered source | starts, with one WARN: it grants nothing, and may be set up for a source that comes later |
| a registered source that no pattern matches | starts, with one WARN that lists the names |

The first three are checked in `SecurityPolicy` itself, which throws
`StartupRefusalException`, and before that in the property validator, after its
existing role checks, so Spring reports `DataPrismConfigurationException`. Plain Java
and an application `SecurityPolicy` bean are therefore covered. The rows about
registered sources need the catalog. They are Spring only and read the effective
`SecurityPolicy` bean. In plain Java a name that matches nothing grants nothing.

A full name is refused because a typo in it would otherwise look like missing data.
The cost: a policy shared by environments with different sources must use prefixes or
differ between them. Turning the refusal into a warning later is compatible.

## 6. Denials

No new client code and no change to the audit format.

| Case | Client | Audit |
|---|---|---|
| targeted or described source not permitted | `SOURCE_NOT_AVAILABLE` | `catalog=REFUSED:CATALOG_SOURCE_NOT_PERMITTED` |
| `follow` to a source not permitted | `LINK_INVALID` | `link=REFUSED:LINK_TARGET_NOT_PERMITTED`, not counted by the limiter |
| `list_sources`, no permitted source | an empty list | `ALLOW` |
| untargeted call, no permitted source serves the entity type, for whatever reason | `SOURCE_NOT_AVAILABLE` (today `NO_SOURCE_DATA`) | `catalog=REFUSED:CATALOG_NO_PERMITTED_SOURCE` |
| a permitted source serves the type and returns no record | `NO_SOURCE_DATA`, unchanged | unchanged |

The fourth row changes so that "not permitted" does not read as "no data about this
subject". It is the same whether a hidden source serves the type or none does, so it
does not reveal hidden sources. Because hidden sources stay hidden, a caller with fewer
sources also sees fewer inconsistency findings, with no marker. `docs/tools.md` must
say so.

## 7. Tests that must exist

- The two-role case of section 3, which fails if sources are joined across roles.
- One test per startup code that asserts the exact code: all in Spring, the first three
  also in plain Java. The 0.8 policy unchanged is one of them.
- A caller whose two roles grant different sources to `list_sources` and
  `get_entity_context`, and a link that `follow` may not use.
- Every row of section 6, for each tool it names.
- A link and a page link issued before a policy narrows, used after it.
- An application `SourceVisibility` bean is refused.
- Binding of an empty list, a comma-separated environment value and a `"*"`.

## 8. Suggested split

1. Contract, enforcing nothing yet: core, security, property binding with its
   `docs/configuration.md` row, frozen lists. The old constructors stay for this step.
2. Fixtures, in parallel after 1: (a) mcp, orchestration and connector tests;
   (b) autoconfigure and server tests; (c) integration tests, load test, quickstart,
   Docker and the examples.
3. Enforcement, alone: `SourceLabels`, denials, removal of the old constructors, and the
   startup checks with their `RefusalGuide` hints, `docs/configuration.md` rows and
   `codes.txt` lines. A missed Java fixture is then a compile error. YAML and
   environment fixtures fail only at runtime, so this step also starts the quickstart,
   Docker, soak and example configurations.
4. Prose docs, `server.json`, the changelog and the 0.9 migration notes.

Steps 1 and 3 add their names to the register, and step 3 amends `design/catalog.md`.
The new 0.9 tools' last enforcement tests depend on step 3.
