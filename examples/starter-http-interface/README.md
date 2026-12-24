# Starter example: a `@DataPrismSource` HTTP interface

One protected MCP endpoint (`POST /mcp`) over a library-loans API. All data is invented.

## What it shows

`LoanLookup.java` is a Spring HTTP interface with a `@PostExchange` lookup, and `Loan.java` is what it returns. Data Prism implements the interface. The answer to `get_entity_context` is scrubbed before it leaves: the borrower's name is replaced, and a
field nobody classified is refused.

## Run it

Edit `src/main/resources/application.yaml` for your identity provider (the `spring.security.oauth2.resourceserver.jwt`
settings), and `dataprism.sources.loans.base-url` for your API. Both must use HTTPS. Then build from the repository root:

```sh
./mvnw -B -pl examples/starter-http-interface -am package -DskipTests
```

and start it from this directory, with a random key of at least 32 bytes:

```sh
export LIBRARY_HMAC_KEY="$(openssl rand -base64 32)"
java -jar target/data-prism-example-starter-http-interface-*.jar
```

The key decides the pseudonyms. Keep it in your secret store, and never commit it.

The test starts the application against an in-process API and token issuer:
`./mvnw -B -pl examples/starter-http-interface -am test`.

## Required settings

| Setting (`dataprism.` unless it starts with `spring.`) | What it decides |
|---|---|
| `spring.application.name` | the audit writer id |
| `spring.security.oauth2.resourceserver.jwt.issuer-uri`, `audiences`, `jwk-set-uri` | which tokens are accepted |
| `security.caller-claims.principal`, `roles`, `investigation` | which claims say who is calling and why |
| `security-policy.case-authorisation`, `client-allowlist` | here `token-trusted` and `unrestricted`. A real deployment supplies a `CaseAuthorizer` bean and lists its clients in `allowed-clients` |
| `security-policy.purposes`, `roles` | which purposes are allowed and what each role may do |
| `privacy.hmac-key.key-id`, `environment-variable` | which key derives the pseudonyms. The application class supplies the `HmacKeyReferenceResolver` that reads it |
| `audit.sink` | where audit events go |
| `sources.loans.base-url`, `sources.loans.timeout` | your API and how long to wait for it |

Everything else keeps its default, and the startup log lists each default.
