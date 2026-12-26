# 353 — Give the example application, the starter examples, Docker and the load test their role sources

**Repo:** .
**Release:** 0.9.0
**Depends on:** 350, 377, 361, 365
**Owns:**
- data-prism-integration-tests/src/main/java/io/github/aindriub/dataprism/example/DataPrismAssembly.java
- data-prism-integration-tests/src/main/java/io/github/aindriub/dataprism/example/ExampleApplication.java
- data-prism-integration-tests/src/main/resources/application.yaml
- data-prism-integration-tests/src/test/java/**
- data-prism-integration-tests/src/test/resources/embedded/application.yaml
- data-prism-quickstart-extension/src/test/java/io/github/aindriub/dataprism/quickstart/extension/QuickstartSmokeIT.java
- docker/server/application.yaml
- examples/starter-yaml/README.md
- examples/starter-yaml/src/main/resources/application.yaml
- examples/starter-record/README.md
- examples/starter-record/src/main/resources/application.yaml
- examples/starter-http-interface/README.md
- examples/starter-http-interface/src/main/resources/application.yaml
- load-test/src/main/java/io/github/aindriub/dataprism/loadtest/ServerProcess.java
- load-test/src/test/java/io/github/aindriub/dataprism/loadtest/ServerProcessTest.java

## Goal
354 refuses to start with a role that has a tool capability and no source pattern. These are the configurations that a person copies or runs, and the integration tests around them. Give each its `role-sources` first.

## Context
Line numbers are at 8427d32d.
- `docker/server/application.yaml` is copied into the server image (`docker/server/Dockerfile:46`). The quickstart, the two-member files and the soak overlay all start from it, so they need no change of their own: `compose.soak.yaml` overrides the entries of `roles`, not of `role-sources`.
- A user may mount other adapters into that image. A full source name that is not registered will refuse startup, so the image uses `"*"`, with a comment that a real deployment names its sources.
- The three starter examples are there to be copied. They name their one source.
- `ExampleApplication.shippedSecurityPolicy` (:172) and `DataPrismAssembly` (:170) are the stdio development policy; `ShippedDefaultsTest` reads the first.
- `ServerProcess` adds the capabilities in two places (:100 and :172). `load-test` is not a module of the reactor.
- `SecurityPolicyYamlCharacterisationTest` pins the text of a policy. Its one policy that loads with a capability needs a pattern.
- In YAML a bare `*` is an alias marker: write `"*"`.

## Acceptance
- [ ] AC1 Every configuration in Owns that gives a role a tool capability gives the same role a pattern. The Outcome lists every file that `git grep` finds with such a role, and says why any of them needs nothing.
- [ ] AC2 Each starter example grants its own source by name, in its YAML with the comment `# required`, and in the settings table of its README. No example uses `"*"`.
- [ ] AC3 `docker/server/application.yaml` grants `"*"` with the comment described above.
- [ ] AC4 In a scratch copy without the old constructors, where `SecurityPolicy` also refuses a role that has a tool capability and no pattern, the tests of `data-prism-integration-tests`, `data-prism-quickstart-extension` and the three examples pass, integration tests included.
- [ ] AC5 No assertion loses strength and no test is removed. An assertion that pins the text of a policy may gain the pattern.
- [ ] AC6 `load-test/run.sh --build-only` passes: it builds the server and runs the harness's own tests.
- [ ] AC7 `./mvnw -B verify` passes.

## Checks
- `scratch` read — AC1, AC4
  how: the Outcome gives the list, the scratch-copy command and its result.
- `diff` read — AC2, AC3, AC5
  how: the YAML, the READMEs and the changed test lines say what the criteria ask.
- `harness` command — AC6
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 load-test/run.sh --build-only`
- `verify` command — AC7
  run: `systemd-run --user --scope -q -p MemoryMax=8G -p MemorySwapMax=0 ./mvnw -B verify`

## Running tests
- Put a hard memory limit on every Maven run, as the commands above do: `systemd-run --user --scope -q -p MemoryMax=<n>G -p MemorySwapMax=0`. One Maven process at a time.
- Do not run `mvn install`. Never read `~/.m2/settings.xml`, `~/.m2/settings-security.xml`, `~/.gnupg` or any other credential file. Never use a keychain.
- Test data is invented, with `.invalid` or `.example` domains. Mutations run in a scratch copy.

## Out of scope
- Starting the containers: 354 does it, with the refusal in place.
- `docs/`, `server.json` and the commands in the guides: 358. The template of 282.
