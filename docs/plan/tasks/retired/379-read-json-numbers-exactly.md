# 379 — Read JSON numbers exactly, so that two of them are compared by the value the source sent

**Repo:** .
**Release:** 0.9.0
**Depends on:** 354, 378 (354: decided, orchestrator, 2026-12-28; the owner may still change it. They share files, and only the wave order kept them apart)
**Owns:**
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonDataSourceAdapter.java
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ExactJsonBodies.java *(new)*
- data-prism-connectors-rest/src/main/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonScrubbingEngine.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/NumberText.java *(new)*
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/ComparableValues.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/JsonTreeScrubbingEngine.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/SourceRecordWalker.java
- data-prism-core/src/main/java/io/github/aindriub/dataprism/core/engine/SourceValues.java
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/NumberTextTest.java *(new)*
- data-prism-core/src/test/java/io/github/aindriub/dataprism/core/engine/ComparableValuesTest.java *(AC14)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ExactJsonNumbersTest.java *(new)*
- data-prism-connectors-rest/src/test/java/io/github/aindriub/dataprism/connectors/rest/ConfiguredJsonFindingsTest.java
- data-prism-architecture/src/test/java/io/github/aindriub/dataprism/architecture/ArchitectureTest.java *(insertions only: the allowlist entry and the read-only rule for the new reader)*
- data-prism-validation/src/main/java/io/github/aindriub/dataprism/validation/RawValueLeakValidator.java
- data-prism-validation/src/test/java/io/github/aindriub/dataprism/validation/RawValueLeakValidatorTest.java
- docs/tools.md
- docs/protect-your-own-api.md
- data-prism-orchestration/src/main/java/io/github/aindriub/dataprism/orchestration/DefaultContextOrchestrator.java *(the prohibited set of `follow`, and the subject that every read is charged to, only)*
- docs/architecture.md *(the two paragraphs on who may build or name a JSON mapper)*

## Goal
A JSON number with a decimal point or an exponent is read as a double before anything looks at it, so 378 can report different numbers as agreeing and equal ones as differing. Compare two JSON numbers by the value the source sent, however many digits it has. A number with a huge exponent costs no memory.

## Context
Line numbers are at d8b9e9da. Tasks 378 and OD-378-2 state the limit this task removes. Class names without a path are in the files under Owns, or are found by name.

- OD-378-4 (2026-12-27) changed whose value a field is: `ComparableValues.of` and `ownRootFields` take the requested id, and their line numbers below are from before that.
- The requested id is always a text, and `ComparableValues.scalar` gives a record's own ids as text to match it. So the text of OD-379-1 also decides when a number id matches: OD-379-5.

**Who reads the body**

| Route | Where | Client | Mapper |
|---|---|---|---|
| Configured JSON source | `ConfiguredJsonDataSourceAdapter.java:39` asks `RestDataSourceAdapter.java:107` for an `ObjectNode` | Data Prism's: `ConfiguredJsonSourcesInitializer.java:70`, `MutualTlsRestClients.java:40` | the default converter of Spring Framework. Not Spring Boot's, so `spring.jackson.*` has no effect |
| `@DataPrismSource` record or interface | `DeclaredSourcesRegistrar.java:305`, `:355` | Data Prism's: `DeclaredSourceSettings.java:95` | the same |
| Either public constructor, called by an adopter | `ConfiguredJsonDataSourceAdapter.java:35`, `RestDataSourceAdapter.java:48` | the adopter's | the adopter's (Spring Boot's, if they inject its `RestClient.Builder`) |

- In a Java-first record a `BigDecimal` component is already exact on every route. A `double` loses digits by its own type. A `JsonNode`, `Object` or `Number` component gets a double.
- With Jackson's `USE_BIG_DECIMAL_FOR_FLOATS` the tree holds a `DecimalNode`, digits as sent. Probed on 3.1.8.

**What a decimal node changes downstream.** Probed on 2026-12-26. "Plain" asks whether the step can write an exponent of a billion out in digits.

| Place | Output changes? | Plain? |
|---|---|---|
| `SourceRecordWalker.java:599` (behind `SourceTree.of`) | Yes: it strips trailing zeros, so 1200.0 becomes `1.2E+3` and 5.0 becomes `5`. A double is copied as it is (:596) | No |
| Token and hash text, `JsonTreeScrubbingEngine.java:453`, `:455` | Yes, see OD-379-1 | No: `asString` uses the short form |
| Subject text, `JsonTreeScrubbingEngine.java:482`, `ConfiguredJsonScrubbingEngine.java:270` | Yes, for an identifier sent with a point or an exponent. The second reads the unwalked body, where 1200.0 and 1200.00 become two texts | No |
| `Generalizer.java:34` | Only where the double was wrong: 999.99999999999999999 is now under a bound of 1000. 1E400 gets the top band; today it throws a Jackson exception that is not a refusal | No: `compareTo` compares the magnitudes first |
| Prohibited values, `SourceValues.java:142`, and `RawValueLeakValidator.java:81` | Yes. Both sides are walked, so number against number still matches. A text `4200.0` elsewhere in the response matches today and would not match `4.2E+3` | No |
| `SensitiveDataScanner.java:152` | Yes, see OD-379-4 | No |
| `ResponseSize.java:275` | Exact, as the output mapper writes the same text. A number can now be 1,000 characters long, not about 24 | No |
| Output mapper, `DataPrismObjectMapper.java:30`, `GetEntityContextTool.java:161` | Yes: a passed-through number shows the walker's text, and 1E400 is a number, not the text `"Infinity"` | No, while `WRITE_BIGDECIMAL_AS_PLAIN` stays off |
| Link key, `LinkBuilder.java:307` | Yes: 10000000.0 in configured JSON is sealed as `10000000.0`, not `1.0E7`. That is what the source sent, so the file does not change | No |
| `ComparableValues` (378) | Exact; its 64-character rule already covers decimals | No, by that rule |

- Two calls would write the digits out: `toPlainString()` (runs out of memory) and `toBigInteger()`. No step above calls either on a source value.
- Jackson refuses a number longer than 1,000 characters, today as well.
- `ArchitectureTest.java:108` lists the classes that may make a mapper, and `:403` holds the readers among them to reading.

## Contract
- A configured JSON source's body is read with every number exact.
- One class makes the exact reader. It only reads, it is not public, and it is on the architecture allowlist.
- Two numbers that are equal in value are equal to the subject rules of 378, whatever form each was sent in.
- The raw-value leak check refuses every response it refuses today, apart from a match on the text `Infinity`.
  So `RawValueLeakValidator` also checks a decimal in the response by the text a double gave it (added to Owns by the orchestrator, 2026-12-28): one engine alone cannot see a sensitive value of another source.
  Every raw value goes into the prohibited set in all the forms its number can be shown in: as sent, plain, and the text a double gave it. That holds for the chained key and the resolver's keys of a `follow` too, which are sealed as sent, so one method makes the forms for both.
- No number reaches the engine inexact. A body that arrives with a double or a float in it was not read exactly, and that source fails (OD-379-7).
- No step writes out the digits of an exponent. A number whose plain form is longer than 64 characters keeps its short form.
- No message, log line or audit entry carries a number that could not be read.

## OD-379-1 (decided (a), coordinator, 2026-12-27): the text a number is tokenised and shown as
Decided (a), chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.

Some tokens change whatever is chosen: two numbers that share a double share a token today. Tokens last for one scope, so a scope that is open during the upgrade sees both.

| Sent | Today | (a) | (b) | (c) |
|---|---|---|---|---|
| JSON 1200.0 | `1200.0` | `1200` | `1.2E+3` | `1200.0` |
| JSON 10000000.5 | `1.00000005E7` | `10000000.5` | `10000000.5` | `1.00000005E7` |
| JSON 1234567890123456.80 | `1.2345678901234568E15` | `1234567890123456.8` | `1234567890123456.8` | `1234567890123456.8` |
| Java-first `BigDecimal` 1200.00 | `1.2E+3` | `1200` | `1.2E+3` | `1.2E+3` |

- **(a), chosen:** the plain form that 378 compares by, for the token, hash and subject text of every number, Java-first too, and for a passed-through JSON number. Sources that agree then show one token, and 0.9.0 is the last release that can change it. Cost: the tokens of Java-first numbers with trailing zeros change as well.
- (b), rejected: what the engine gives with no further change. Java-first keeps its tokens, but a model is shown `1.2E+3` for 1200.0, and JSON 1200.0 and 1200 still differ in token.
- (c), rejected: today's text wherever the double holds the same value. The fewest tokens change, but two rules for one number are frozen.

With (a) or (b), a sensitive 5.0 also prohibits the text `5` in the response, as a sensitive 5 does today.

## OD-379-2 (decided (a), coordinator, 2026-12-27): whose client is read exactly
Decided (a), chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.

- **(a), chosen:** a configured JSON source always, also with an adopter's own `RestClient`, whose other converters and settings are kept. Java-first records are left alone: `BigDecimal` is exact already, and the docs say to declare it.
- (b), rejected: only clients that Data Prism builds. The adopter's settings are never touched, but the same source file then compares differently in two applications.
- (c), rejected: (a), and `JsonNode`, `Object` and `Number` components of `@DataPrismSource` records. More is exact, but an adopter's code that casts such a value to `Double` breaks.

## OD-379-3 (decided (a), coordinator, 2026-12-27): an exponent too large for a `BigDecimal`, such as 1E2147483648
Decided (a), chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.

Read exactly, it throws a `NumberFormatException` whose message quotes the number. It is not a Jackson exception. Today it is read as infinity.
- **(a), chosen:** that source fails, as for any body that cannot be read, and the message is dropped. One absurd number loses the source, and nothing is compared wrongly.
- (b), rejected: read that one number as a double. The source answers, and two such numbers still agree falsely.

## OD-379-4 (decided (a), coordinator, 2026-12-27): the pattern check sees the digits
Decided (a), chosen by the coordinator at the owner's request, 2026-12-27; the owner may still change it.

Today a decimal of ten million or more has an `E` form that no detector matches. Exact, a passed-through 1234567890123456.80 matches the payment-card shape, and 1E1000000000 matches the phone shape through `+1000000000`. Either refuses the whole response, as an integer of 13 to 19 digits does today.
- **(a), chosen:** accept it, and say so in the docs. A card number sent as 4111111111111111.0 is caught, which it is not today. Declaring such an amount with a policy that hides or generalises it avoids the refusal.
- (b), rejected: do not check a number that has a fraction or an exponent. No new refusals, but the check gets a hole.

## OD-379-5 (decided, orchestrator, 2026-12-28): how a number id matches the requested id
Decided, orchestrator, 2026-12-28; the owner may still change it.

A record's number id is matched against the requested id by its plain form only, the form of OD-379-1. The reason is one rule for equal numbers everywhere. The requested id stays the text it is, and an id that the source sends as a text is matched as written.

| Java-first id | Requested | Today | From this task |
|---|---|---|---|
| `BigDecimal` 1200.00 | `1200` | no match (`1.2E+3`) | match |
| `double` 1200.0 | `1200.0` | match | no match |
| `double` 1200.0 | `1200` | no match | match |

## OD-379-6 (decided (a), owner, 2026-12-28): the exact reader and the injected-mapper rule
`ArchitectureTest.springManagedClassesDoNotInjectAMapper` refuses any class that uses Spring and names a JSON mapper, so that no class writes output with the application's mapper. OD-379-2 (a) needs such a class: it copies the reading settings of the client's own mapper.
- **(a), chosen by the owner:** exempt the two classes by full name. The review confirms, before the merge, that neither can write JSON: the read-only rule stops both from calling a mapper's write methods or making a generator, and AC15 covers the write methods the converter inherits. The rule is unchanged for every other class.
- (b), rejected: read the body with Data Prism's own settings. No exemption, but the settings of an adopter's own client no longer apply, which gives up part of AC7.

## OD-379-7 (decided, orchestrator, 2026-12-28): a client whose JSON converter is the adopter's own class
Decided, orchestrator, 2026-12-28; the owner may still change it. Found by the code review (f-z4mn, f-zxeq, f-0xxj): a subclass of Spring's JSON converter was bypassed, and any other converter gave doubles without a sign.
- **Chosen:** only Spring's own converter class gets the exact reader ahead of it. An adopter's subclass or own converter is left to read the body as its author wrote it. If the body then holds a double or a float, the source fails, and one log line names the source and says to switch on `USE_BIG_DECIMAL_FOR_FLOATS` in that converter's mapper. It keeps the contract, and can be relaxed later without breaking anyone.
- A body served as YAML, and `NaN` or an infinity where the client's mapper allows them, are not read exactly either, so they fail the source too. The pages say so.
- Rejected: a warning only. Two different amounts could still agree falsely.
- Rejected: replacing the adopter's converter. Its own reading code would no longer run.

## Acceptance
- [ ] AC1 Over HTTP, for configured JSON sources: 1234567890123456.78 beside 1234567890123456.80, 1E1000000000 beside 1E999999999, and 1E-1000000000 beside 0 each give `INCONSISTENT`. A Java-first `BigDecimal` 12345678901234567.89 beside the same JSON number gives `CONSISTENT`.
- [ ] AC2 JSON 1200, 1200.0, 1200.00 and 1.2E3 give `CONSISTENT` with each other, and every other number case of 378 still holds.
- [ ] AC3 A configured JSON record with 1E1000000000 goes through each privacy action, the comparison, the link code, the size count and the checks without its digits being written out. In a scratch copy, a `toPlainString()` in the number's text fails a named test.
- [ ] AC4 The token, hash, subject and passed-through text of each row in OD-379-1 is the one decided. Two JSON numbers that share a double and differ in value have different tokens.
- [ ] AC5 A response that holds a sensitive JSON 4200.0 of one field as the text `4200.0` in another is refused, as today.
- [ ] AC6 With a bound at 1000, `GENERALIZE` puts 999.99999999999999999 in the band below it and 1E1000000000 in the top band.
- [ ] AC7 AC1 holds as OD-379-2 decides for a configured JSON source built on an adopter's own `RestClient`, and a setting of that client's own mapper still applies. A `double` component of a Java-first record is read as before.
- [ ] AC8 A source that sends 1E2147483648 ends as OD-379-3 decides, and the other sources answer. The number is in no log line (every logger at TRACE), audit entry or response.
- [ ] AC9 A passed-through 4111111111111111.0 is treated as OD-379-4 decides.
- [ ] AC10 No class is added to the mapper allowlist, as the exact reader builds no mapper, and the read-only rule covers the reader and its converter. `springManagedClassesDoNotInjectAMapper` exempts the exact reader and its converter, by full name and in a commit of its own (OD-379-6). No other architecture rule or fixture changes, and that rule is unchanged for every other class.
- [ ] AC15 A test shows that the converter of the exact reader writes nothing: it refuses to write every type, through every `canWrite` it has.
- [ ] AC11 `docs/tools.md` and `docs/protect-your-own-api.md` drop the limit that 378 wrote, and state what is left as plainly: a `double`, `JsonNode`, `Object` or `Number` in a Java-first record; a number longer than 1,000 characters; the outcomes of OD-379-1, OD-379-3, OD-379-4 and OD-379-5.
- [ ] AC12 In a scratch copy each mutation fails a named test: the body read with doubles; the prohibited values without today's text; the subject compared as text.
- [ ] AC13 `./mvnw -B verify` passes, and no characterisation file is in the diff.
- [ ] AC14 Each row of OD-379-5 holds in `ComparableValuesTest`: in a record whose own id is another one, a nested object and a field with `subject=` are compared as the record's own where their number id matches the requested id, and left out where it does not.

- [ ] AC16 (OD-379-7) A client with a subclass of Spring's JSON converter, one with a converter of another kind, and one whose converter configuration swaps the reader's mapper: each reads a body without decimals as before, and a body with one is either exact or fails that source. The subclass's own `read` runs. The log line holds no value from the body.
- [ ] AC18 The read budget charges one subject for one number, by one method for every read: an id or key that is written as a decimal is charged by its plain form, in a direct call as in a follow and for the resolver, so that 1200.5, 1200.50 and 12005E-1 are one subject, and an id read directly and then followed is not counted twice. Any other id is charged by its text.
- [ ] AC17 A `follow` whose target shows the chained key as a number in another form is refused, as today: key 10000000.0 beside 10000000.0, and 1200.00 beside 1200.00. Also where the target shows the text the double gave the key (`1200.5` for 1200.50), as a text or as a number, and where the target is a Java-first record with a `double`.

## Checks
- `text` test — AC3, AC4, AC14
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-core -am test -Dtest=NumberTextTest,ComparableValuesTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-core/target/surefire-reports/TEST-*.xml`
  min-passing: 22  max-skipped: 0
- `json` test — AC1 to AC9
  run: `systemd-run --user --scope -q -p MemoryMax=6G -p MemorySwapMax=0 ./mvnw -B -pl data-prism-connectors-rest -am test -Dtest=ExactJsonNumbersTest,ConfiguredJsonFindingsTest -Dsurefire.failIfNoSpecifiedTests=false`
  report: `data-prism-connectors-rest/target/surefire-reports/TEST-*.xml`
  min-passing: 38  max-skipped: 0
- `diff` read — AC3, AC10, AC11, AC12, AC13
  how: the architecture diff only inserts; the pages say what AC11 asks; no characterisation file is in the diff; the Outcome names the test each mutation failed.
- `verify` command — AC10, AC13
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- `LinkBuilder`: a Java-first `BigDecimal` key of 1200 is sealed as `1.2E+3` today. A follow-up; 340 owns the file.
- How a passed-through Java-first number is written: `SourceRecordWalkerParityTest` pins it.
- An adopter's own adapter class that reads its own body.
- The changelog and migration lines (which tokens change, what is newly refused, and that a number id now matches the requested id by its plain form only, with both directions of OD-379-5): put them in the Outcome for 281.
- Not beside this task, as they share files: 351 (connector tests), 371 (`ArchitectureTest`), and 281, 306, 349, 358 and 359 (the two pages).

## Outcome

Landed 2026-12-28, verified at `5414cc7792f03f4b2d80206ec6b860b8cb26d7eb`. A configured JSON source is now read with every number exact, and `NumberText` gives each number one plain text, which is compared, tokenised, hashed, matched as an id and, for a configured source, shown. `ExactJsonBodies` is the exact reader. `RawValueLeakValidator`, `DefaultContextOrchestrator` and `docs/architecture.md` joined Owns during review, and AC15 to AC18 were added.

A whole verify at the verified SHA passed (6,998 tests, 0 failed, 42 skipped), before 372 and 384 were on the branch; the merged result was not verified as a whole. Four code reviews ran at high effort with three fix rounds, and the last found nothing to fix in the round. Acceptance was approved.

Changelog and migration lines for 281, as they are true at the verified SHA.

Changed results:

- A configured JSON source is read with every number exact, also over an application's own `RestClient`, whose mapper settings still apply, where Spring's own JSON converter reads the body. A comparison can now give `INCONSISTENT` for numbers that agreed as doubles, and the reverse.
- Tokens, hashes and subjects are made from the plain form (OD-379-1). This changes them for JSON numbers with a decimal point or an exponent and for Java-first numbers whose old text had a trailing zero or an exponent. A scope that is open during the upgrade sees both.
- A passed-through number of a configured source is shown in its plain form: 1200.0 is `1200`, and 1E400 is a number, not the text `"Infinity"`. A number below 0.000001 is written with an exponent, and one whose plain form is longer than 64 characters keeps its short form. How a Java-first number is written does not change.
- `GENERALIZE` bands the exact value: 999.99999999999999999 is below a bound of 1000, and 1E400 is in the top band instead of an error.
- A number id matches the requested id by its plain form only (OD-379-5). A `BigDecimal` 1200.00 now matches `1200`, a `double` 1200.0 now matches `1200`, and a `double` 1200.0 no longer matches `1200.0`.
- A resolver and a direct read receive a key as the source sent it (1200.50, not 1200.5), so a lookup can find something else or nothing, and the audit subject token of a follow is of that text (from reading the code, not run).

Newly refused:

- A passed-through number with a fraction or an exponent whose digits match a detector refuses the response (OD-379-4): 4111111111111111.0 has the payment-card shape.
- A sensitive number also prohibits its plain form: a sensitive 5.0 refuses `5`, and a sensitive 0.0 refuses 0.
- A passed-through exact number is refused where the text a double gives it equals a sensitive value of any source.
- A `follow` is refused where the target shows any form of the chained key or of a resolver's key: as sent, plain, or the double text. This includes a text id written as a decimal (key `1.50` refuses `1.5`).
- A source fails where its body was not read exactly (OD-379-7): a converter of the application's own, or a subclass of Spring's, that leaves a `double` or `float`; a `NaN` or an infinity; by default a decimal in a YAML body; and an exponent too large for a `BigDecimal`, such as 1E2147483648. A body that the exact reader cannot read now fails without the parser's message or cause.

Read budget:

- A read counts one subject for one number: an id or key written as a decimal is charged by its plain form, in a direct read, a follow and a resolver call, so 1200.0 and 1200 share one counter. A text id counts too: `1.1` and `1.10`, or `12E3` and `12000`, now share one.
- During a rolling upgrade, old and new members may count one id under two texts (f-5dkw, from reading the code). An id sent as 1200.50 can get up to twice `scope-read-budget` until the old members are gone, and reads that old members counted do not carry over in that scope. The scope total still holds.

For 389, the new public surface in core is `NumberText`, `SourceValues.addForms` and `SourceValues.chargedSubject`.

Mutations in scratch copies, each failing a named test:

| Mutation | Failing test |
|---|---|
| `toPlainString` in the number text | `NumberTextTest#aHugeExponentCostsNothingInAnyText` (out of memory) |
| body read with doubles | `ExactJsonNumbersTest#numbersThatShareADoubleAreInconsistent` and others |
| prohibited values without the double text | `ExactJsonNumbersTest#aSensitiveNumberElsewhereInTheResponseIsRefused`, `NumberTextTest#anExactNumberIsProhibitedInItsShortItsPlainAndTheTextADoubleGaveIt` |
| subject compared as text | `ComparableValuesTest#aNumberIdMatchesTheRequestedIdByItsPlainFormOnly` |
| leak check without the double text | `RawValueLeakValidatorTest#anExactNumberIsMatchedByTheTextADoubleGivesIt` |
| leak check without the zero case | `RawValueLeakValidatorTest#anExactZeroIsMatchedByNegativeZero` |
| leak check without the infinity guard | `RawValueLeakValidatorTest#anExactNumberIsNeverMatchedByInfinity` |
| reader `canWrite` true, or `writeInternal` not overridden | `ExactJsonNumbersTest#theExactReaderWritesNothing` |
| subclass of Spring's converter wrapped too | `ExactJsonNumbersTest#aSubclassOfSpringsConverterReadsItselfAndFailsItsSourceOnADouble` |
| registered `ObjectNode` mapper not copied | `ExactJsonNumbersTest#aMapperTheClientRegisteredForObjectNodeKeepsItsSettings` |
| `float` not treated as inexact | `ExactJsonNumbersTest#aFloatInTheBodyFailsItsSource` |

Limits, as `docs/tools.md` states them: in a Java-first record only a `BigDecimal` or a whole-number type is exact, and a JSON number longer than 1,000 characters fails its source. Not on the pages: texts longer than 1,100 characters are not parsed as numbers, and the pages do not say that the read budget counts a decimal by its plain form (f-151z).
