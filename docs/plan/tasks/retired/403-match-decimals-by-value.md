# 403 — Match a decimal by its value in the leak check, and seal a chained number without an exponent

**Repo:** .
**Release:** 0.9.0
**Depends on:** 340, 379, 402
**Owns:**
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/NumberText.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/SourceValues.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/NumberTextTest.java
- data-prism-validation/src/main/java/io/github/aindriub/dataprism/validation/RawValueLeakValidator.java
- data-prism-validation/src/main/java/io/github/aindriub/dataprism/validation/SensitivePatternValidator.java *(the names it redacts only)*
- data-prism-validation/src/test/java/io/github/aindriub/dataprism/validation/RawValueLeakValidatorTest.java
- data-prism-validation/src/test/java/io/github/aindriub/dataprism/validation/CrossValidatorKeyRedactionTest.java
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/links/LinkBuilder.java *(the text of a number key only)*
- data-prism-orchestration/src/test/java/io/github/aindriub/dataprism/orchestration/links/LinkBuilderTest.java
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ExactJsonNumbersTest.java
- docs/tools.md *(the paragraphs on numbers only)*
- docs/protect-your-own-api.md *(the same paragraphs only)*

## Goal
The raw-value leak check compares texts, so a sensitive decimal gets out when the response holds the same number written in another way. Match decimals by value, whatever form either side is written in. Seal a chained number in a form that a target can look up. These are the three P3 findings of the outside review of PR 336 (336-1 to 336-3).

## Context
Line numbers are at a433e6fe. "Run" means a scratch program against the classes of that commit, not a test of the build.

**The three findings: all confirmed, and each is wider than it was filed.**

| Finding | Cause | Run |
|---|---|---|
| 336-1 | `SourceRecordWalker.java:658` strips trailing zeros before `SourceValues.prohibited` sees the number, for a Java-first `BigDecimal` too, so the form the source sent is lost. `SourceValues.addValue` (:197) adds the short, plain and double texts of what is left | Sensitive 1200.50 holds only `1200.5`: the text `1200.50` is shown. So are `1200.00` beside 1200.00, and `1E7` beside 1E7. Also the other way round: a sensitive text `1200.50` beside a number 1200.50 |
| 336-2 | `RawValueLeakValidator.java:82` checks a number by `asString()`, and an exact one by its double text. It never checks the plain form | Sensitive 1200 (or the text `1200`) beside a Java-first `BigDecimal` 1200 is shown, as `1.2E+3`. The same for a Java-first `double` 1200.0. In a configured source `showPlain` hides the fault, except below 0.000001, where the node is `1E-7` and `0.0000001` is held |
| 336-3 | `LinkBuilder.java:308` seals `asString()` of the node | JSON 1.0E7 and 1E7 were both sealed as `1.0E7` in 0.8.0, and are `1.0E+7` and `1E+7` now. Not new, and worse: a Java-first `BigDecimal` 1200 is sealed as `1.2E+3`, so its follow asks the target for `1.2E+3` |

**Every place that writes a number as text for one of the three uses**

| Use | Place | Text |
|---|---|---|
| Prohibition | `SourceValues.addValue` :197, called at `SourceValues` :154 and :168, `SourceRecordWalker` :707 and :958 | short, plain, double text; `-0.0` for a zero |
| | `SourceValues.addForms` :164, called for the chained key and the resolver's keys at `DefaultContextOrchestrator` :896 and :897 | as sent, then as above |
| | `SourceRecordWalker.addText` :1032, map keys and strings of a refused position | as written |
| Leak check | `RawValueLeakValidator` :82 (a value), :93 (its double text), :67 (a property name) | `asString()`; double text; as written |
| | `SensitivePatternValidator` :78 and :87, the names it redacts from its own paths | as written |
| Sealed key | `LinkBuilder` :308 | `asString()` |
| Read budget | `SourceValues.chargedSubject` :176 | plain form; correct, stays |

**Neighbouring forms, run**

| Form | Today | Here? |
|---|---|---|
| Whole number with an exponent (`1E3`), trailing zeros (`1200.00`), zero (`0.00` beside 0.00, and `double` -0.0 beside 0.0) | shown | yes |
| `double` and `float` leaf of a Java-first record | plain form not checked | yes |
| Number as a property name: a `Map<BigDecimal, …>` key `1200.50`, a `double` key `1200.0` | shown | yes |
| A number as a text in the response, `"1200.00"` beside 1200 | shown | yes |
| A sensitive text `1.0` beside a whole number 1 | shown, and `ExactJsonNumbersTest.aSensitiveTextRefusesNoIntegerOfTheSameValue` (:543) holds it | OD-403-2 |
| Tokens, hashes, subjects, comparison, the budget | all from `NumberText.of` | correct, no change |

- `NumberText.of` already gives equal numbers one text, also where the plain form would pass 64 characters. So one form on both sides is enough, and no list of spellings is needed.
- `SourceValues.DECIMAL_TEXT` (:37) and `writtenAsDecimal` (:182) already say when a text is a decimal. They are private, and the validator is in another module.

## OD-403-1 (decided (a), orchestrator, 2026-12-29; the owner may still change it): the text a chained number is sealed as (336-3)
The sealed text is what the target source or the key resolver is asked for. It also makes the subject token of the follow.

| Key | 0.8.0 | `main` now, and (c) | (a) | (b) |
|---|---|---|---|---|
| JSON 1.0E7 | `1.0E7` | `1.0E+7` | `10000000` | `10000000` |
| JSON 10000000.0 | `1.0E7` | `10000000.0` | `10000000.0` | `10000000` |
| JSON 1200.50 | `1200.5` | `1200.50` | `1200.50` | `1200.5` |
| JSON 1200.0 | `1200.0` | `1200.0` | `1200.0` | `1200` |
| Java-first `BigDecimal` 1200 | `1.2E+3` | `1.2E+3` | `1200` | `1200` |
| Java-first `double` 1.0E7 | `1.0E7` | `1.0E7` | `10000000` | `10000000` |

- **(a), chosen:** the plain form where the text has an exponent, else the text as it is on `main`. 379 decided that a key is sealed as sent, and its tests hold that for 1200.50 and 10000000.0. (a) keeps it, and changes only keys that no lookup is likely to find. An operator who upgrades has one line to read: a target or resolver that expects `1.0E7` must take `10000000`.
- (b): the plain form always. One number is one key, as in tokens and the budget, and JSON 1200.50 is again what 0.8.0 sealed. But 1200.0 becomes `1200` for every operator, a target that keeps its zeros is not found, and it reverses 379.
- (c): no change of code, a migration line in 281. An operator whose target knows `1.0E7` must accept `1.0E+7` as well, and a Java-first 1200 stays a link that finds nothing.

What was issued before the upgrade, under each option:
- **Links:** a link carries its key inside, and opening it does not change. An old link still opens until it expires and asks for the text it was sealed with. A link lives 30 minutes by default and never longer than its scope. The leak check and the budget treat both texts as one number.
- **Subject token of a follow:** made from the sealed text. For a key whose text changes, a follow of an old link and one of a new link show two tokens, in the response and in the audit, until the old link expires. (c) has this too against 0.8.0, for 1.0E7, 10000000.0 and 1200.50.
- **Stored pseudonyms, tokens and hashes:** no option changes one. They are made from the plain form since 379.
- After 0.9.0 is published the text is frozen, so it is decided here.

## OD-403-2 (decided (a), orchestrator, 2026-12-29; the owner may still change it): a sensitive text beside a whole number
Matching by value could also refuse the whole number 0 because a sensitive field holds the text `0.00`.
- **(a), chosen:** a sensitive text written as a decimal is matched by value against anything written with a point or an exponent, and not against a whole number, as today. A source that sends its amounts as text would otherwise be refused for every count of 0. What is left: a sensitive text `1200.00` beside a whole number 1200 is shown.
- (b): match that too. Nothing is left, but many correct responses are refused, and the test at :543 is reversed.

## Contract
The tables follow (a) of both decisions.
- One method in core gives the form a value is matched by: `NumberText.of` for a number, and for a text written as a decimal the same form of that number. The validators, `addForms` and `chargedSubject` use it. No second pattern or parser is added.
- The leak check compares by that form, after `Text.canonical`, next to every comparison it makes today:

| Sensitive value | Beside a whole number, or a text without a point or exponent | Beside a decimal: a `BigDecimal`, `double` or `float`, or a text or property name with a point or exponent |
|---|---|---|
| a number, in any form | match by value, as today | match by value |
| a text written as a decimal | no match (OD-403-2) | match by value |
| any other text, such as `1200` | match as text, as today | match by value where it is the plain form of that number |

- A text is written as a decimal also with no digit on one side of its point: `.50`, `-.75`, `1200.`. A point with no digit at all is not a number.
- The forms of the raw values are made once a decimal is met, and not for a check that meets none, such as the check of a link name.
- Nothing that is refused today is let through.

**Amended (orchestrator, 2026-12-29, the owner may still change it):** the first point settles finding f-1by1. Those texts have a point, so the table asks for the match, and no operator could tell from the docs that they get out. The second settles f-0rb3: a call with 200 decimals took 7.7 s where `main` took 2 s.
- Both validators redact the same property names from their paths, by the same rule.
- Fail closed. A text that is written as a decimal and is longer than the parser reads (1,100 characters) is a violation, since its value is not known. An exponent too large for a `BigDecimal` keeps its own text as its form, as today. An error while a form is made refuses the response and is never read as "no match".
- No digit of an exponent is written out, on either side.
- No message, path, log line or audit entry holds the number.

## Acceptance
- [ ] AC1 (336-1) In a configured source, a sensitive 1200.50 refuses the texts `1200.50`, `1200.500` and `12005E-1`; 1200.00 refuses `1200.00`; 1E7 refuses `1E7`; 0.00 refuses `0.00`. A sensitive text `1200.50` refuses the number 1200.50. The code is `RAW_SOURCE_VALUE`. The same holds for a Java-first `BigDecimal`.
- [ ] AC1a (f-1by1) A sensitive 0.50 refuses `.50` and `.5`, a sensitive -0.75 refuses `-.75`, and a sensitive 1200.00 refuses `1200.`, as a value and as a property name. The texts `.`, `-.` and `.E1` are no numbers and raise no error.
- [ ] AC2 (336-2) A sensitive 1200, and a sensitive text `1200`, refuse a Java-first `BigDecimal` 1200 and a Java-first `double` 1200.0. A sensitive text `0.0000001` refuses the number 0.0000001, Java-first and configured.
- [ ] AC3 A property name is matched as a text is: a map key `1200.50` beside a sensitive 1200.5. The name is in no path of either validator.
- [ ] AC4 A `double` -0.0 and a `double` 0.0 refuse each other. A sensitive text `1.0` still lets a whole number 1 through, as OD-403-2 decides, and `1200.51` is not refused by 1200.5.
- [ ] AC5 A link chained from each key of the OD-403-1 table asks the target for the decided text. The follow is refused, as today, where the target shows that key in any form. Two spellings that give one key toward one target give one link.
- [ ] AC6 A number and a text with an exponent of a billion, on either side, pass through the check and the link code with no digit written out. A decimal text of 1,101 characters is refused.
- [ ] AC7 In a scratch copy each mutation fails a named test: the plain form of a text not checked; the plain form of a `double` not checked; a property name compared as text only; the redaction of the pattern check left as text; `asString()` put back in `LinkBuilder`.
- [ ] AC8 `docs/tools.md` and `docs/protect-your-own-api.md` say that a sensitive number refuses every written form of itself, what OD-403-2 leaves open, and which text a followed number is asked for.
- [ ] AC8a Both pages also say: a sensitive decimal of more than 1,100 characters refuses every decimal beside it, in the whole call; a Java-first `BigDecimal` is asked for without its trailing zeros (1200.50 as `1200.5`); and, as a limit, a whole number of more than 64 digits is not matched with a sensitive number that is written with an exponent (f-59km, f-00sz, f-kd65).
- [ ] AC9 No existing test is removed or weakened, no characterisation or freeze file is in the diff, and `./mvnw -B verify` passes. A fixture that is newly refused is named in the Outcome with its reason.

## Checks
- `core` test — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core -am test -Dtest=NumberTextTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-core/target/surefire-reports/TEST-*NumberTextTest.xml`
  min-passing: two more than on `main` when the task starts  max-skipped: 0
- `check` test — AC2, AC3, AC4, AC6
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-validation -am test -Dtest=RawValueLeakValidatorTest,CrossValidatorKeyRedactionTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-validation/target/surefire-reports/TEST-*.xml`
  min-passing: eight more than on `main` when the task starts  max-skipped: 0
- `link` test — AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-orchestration -am test -Dtest=LinkBuilderTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-orchestration/target/surefire-reports/TEST-*LinkBuilderTest.xml`
  min-passing: three more than on `main` when the task starts  max-skipped: 0
- `json` test — AC1, AC2, AC4, AC5
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=ExactJsonNumbersTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*ExactJsonNumbersTest.xml`
  min-passing: ten more than on `main` when the task starts  max-skipped: 0
- `read` read — AC7, AC8, AC9
  how: the diff, and the Outcome, which names the test each mutation failed.
- `verify` command — AC9
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `SourceRecordWalker`: it keeps stripping zeros. `SourceRecordWalkerParityTest` pins the tree, and matching by value does not need the lost form.
- How a passed-through Java-first number is written (`1.2E+3`).
- A number inside a longer text, with a currency sign, a plus sign, a decimal comma or a thousands separator, and a rounded number. The check matches whole values.
- Two spellings of a text whose exponent is too large for a `BigDecimal`. A source cannot send it as a number (OD-379-3), and refusing the shape would hit hexadecimal ids.
- The keys of a sensitive map, which are not collected as prohibited in any form (run: a sensitive `Map` holds its values only). It is not about numbers, and needs its own look.
- Tokens, hashes, subjects, the comparison and the read budget.
- The changelog and migration lines: put them in the Outcome for 281. New refusals: a text, a `double` or a map key that is another form of a sensitive number, such as `2.0` beside a sensitive 2. And the key text of OD-403-1.
- For 389: name in the Outcome what became public in core.
- Not beside this task, as they share files: 281, 306, 340, 348, 349, 358, 359, 395, 398, 402. Not beside 386, which counts the open mutants of `RawValueLeakValidator`.

## Outcome

Landed 2026-12-29, verified at `f0fe2ae2` after one fix round. The whole verify at that head ran 7,640 tests, 0 failed, 42 skipped. The closing full review at high effort was clean and acceptance was approved. Where the two implementer reports differ, this section follows the later one.

**What changed.** The leak check matches a sensitive decimal by its value, whatever form either side is written in: a text, a `double` or `float`, a `BigDecimal` or a property name. A text with digits on one side of its point only, such as `.50` or `1200.`, is a decimal too (f-1by1). Both validators keep the same property names out of their paths. A chained number is sealed without an exponent. The forms of the raw values are made only once a decimal is met. A key such as `1200.` or `.5` is charged and held as its number, as `1200.0` already was.

**Choices beyond the brief.** A sensitive decimal text of more than 1,100 characters refuses every decimal beside it, because its value is not known (detection method `number-too-long`). `addForms` also holds a whole-number key of more than 15 digits as its `double` text, so that a key with an exponent that is now sealed plain does not let through a target showing that `double`.

**Mutations** (scratch copies; every one below failed a named test unless it is listed as equivalent).

- The five of AC7: the plain form of a text, the plain form of a `double`, the property name, the redaction of the pattern check and `asString()` in `LinkBuilder`.
- Long and unread values: a raw value or a response text too long to read being forgotten, ignored or taken as its own form, and the length limit in `addForms`.
- Matching and keys: canonical text on both sides, the `double` text of an exact number, long whole-number keys, leading zeros and `Infinity`, sealing every number key plain, blank values and the charged subject.
- The fix round: each branch of the wider pattern, and forms made at once or never.
- Equivalent: removing the exact-text comparison of a decimal node; not returning after a decimal in `addForms`; `isBigDecimal()` in place of `isFloatingPointNumber()`. One surviving clause was dead code and was removed.

Not tested: an error thrown while a form is made, because no test can inject one. By reading, it leaves `validate` and the forms unmade, so the response is refused.

**Cost of the fix round's case.** 40 orders of 250 lines with 10,000 sensitive `BigDecimal`s, default caps, 12 cuts, no decimal in the response, best of 3, with 2, 200 and 990 decimals: 0.64, 5.1 and 25.4 s before the fix; 0.37, 1.1 and 4.0 s after it; 0.67, 1.7 and 5.5 s on `main`. A response that holds a decimal still makes the forms once per validator call. The pattern is possessive and matched or refused 10 to 20 million characters in under 0.2 s.

**Public in core (389).** `NumberText.writtenAsDecimal(String)` and `NumberText.matchForm(String)`.

**Tests and fixtures.** No frozen list changed, no new refusal path, and no existing test was removed or weakened.

**Limits.**

1. OD-403-2: a sensitive text written with a point or an exponent is not matched against a whole number.
2. A number inside a longer text, rounded, or written with a plus sign, a comma or a currency sign is not matched.
3. An exponent too large for a `BigDecimal` matches as its own text.
4. A whole number of more than 64 digits and the same number written with an exponent or a point are not always matched, whichever is sensitive (f-0nwe).
5. A whole number written as a text with a leading zero or as `-0` is not matched by value (f-7ne3).

**CHANGELOG (281).** A sensitive number now refuses every written form of itself (a text, a double or float, a map key, for example 2.0 beside a sensitive 2); a decimal text over 1100 characters is refused. A text such as `.50` or `1200.` is matched too, and a text such as `5.` counts as the number 5, so it is refused where 5 is sensitive (f-y40f). "Every written form" holds only with limits 1 to 5, so 281 states them with it.

**MIGRATION (281).** A followed number is no longer asked for with an exponent; a target or key resolver that expected 1.0E7 has to take 10000000, and a Java-first BigDecimal 1200 is asked for as 1200, not 1.2E+3.

**Follow-ups** are in `PLAN.md`. The decisions are in `DECISIONS.md`.
