# Starter example: a YAML-only source

One protected MCP endpoint (`POST /mcp`) over a library-loans API. All data is invented.

## What it shows

`src/main/resources/library-sources.yaml` describes the API: its path, and a classification for every field, including a nested `borrower` object and an `items` array. There is no Java beyond the application class. The answer to `get_entity_context` is scrubbed before it leaves: the borrower's name is replaced, and a
field nobody classified is refused.

## Run it

Edit `src/main/resources/application.yaml` for your identity provider (the `spring.security.oauth2.resourceserver.jwt`
settings), and the `base-url` inside `library-sources.yaml` for your API. Both must use HTTPS. Then build from the repository root:

```sh
./mvnw -B -pl examples/starter-yaml -am package -DskipTests
```

and start it from this directory, with a random key of at least 32 bytes:

```sh
export DATAPRISM_EXAMPLE_HMAC_KEY="$(openssl rand -base64 32)"
java -jar target/data-prism-example-starter-yaml-*.jar
```

The key decides the pseudonyms. Keep it in your secret store, and never commit it.

The token must carry `sub`, `roles` and `case_id` (the names under `security.caller-claims`), `azp` or `client_id`,
and `purpose` (that name is fixed), whose value must be one of `security-policy.purposes`.

The test starts the application against an in-process API and token issuer:
`./mvnw -B -pl examples/starter-yaml -am test`.

## Required settings

| Setting (`dataprism.` unless it starts with `spring.`) | What it decides |
|---|---|
| `spring.application.name` | the audit writer id |
| `spring.security.oauth2.resourceserver.jwt.issuer-uri`, `audiences` | which tokens are accepted |
| `security.caller-claims.principal`, `roles`, `investigation` | which claims say who is calling and why |
| `security-policy.case-authorisation`, `client-allowlist` | here `token-trusted` and `unrestricted`. A real deployment supplies a `CaseAuthorizer` bean and lists its clients in `allowed-clients` |
| `security-policy.purposes`, `roles` | which purposes are allowed and what each role may do |
| `security-policy.role-sources` | which sources each role may call. Here `librarian` may call `library-loans` |
| `privacy.hmac-key.key-id`, `environment-variable` | which key derives the pseudonyms. The application class supplies the `HmacKeyReferenceResolver` that reads it |
| `audit.sink` | where audit events go |
| `json-sources.config-location` | the file that describes the source; `base-url` and `timeout` are inside it |

Everything else keeps its default, and the startup log lists each default.
