# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

**infobip-openapi-mcp** is an open-source Java framework for exposing OpenAPI-documented HTTP APIs as MCP (Model Context
Protocol) servers. It is built on Spring AI and Spring Boot, and is published to Maven Central.

## Build & Development Commands

Project uses Java 21. Make sure that local tooling supports this version. **DO NOT** attempt to downgrade the source
code to earlier Java versions. Look for newer JKD instead, for example using the SDKMAN version manager.

```bash
# Build the project (runs tests + spotless format check)
mvn verify

# Build skipping tests
mvn package -DskipTests

# Run all tests
mvn test

# Run tests for a specific module
mvn test -pl infobip-openapi-mcp-core
mvn test -pl infobip-openapi-mcp-spring-boot-starter -am

# Run a single test class
mvn test -pl infobip-openapi-mcp-core -Dtest=DiscriminatorFlattenerTest
mvn test -pl infobip-openapi-mcp-spring-boot-starter -am -Dtest=ToolCallIntegrationTest

# Apply code formatting (Palantir Java Format via Spotless)
mvn spotless:apply

# Check formatting without applying
mvn spotless:check

# Install git hooks (runs spotless:apply on pre-commit)
mvn install -Pgit-hook

# Check version of Java that is used by maven
mvn --version

# Check available Java versions with sdkman
PAGER=cat sdk list java | grep -E 'installed|local'

# Pick identifier of installed Java version equal or greater than 21 (for example 25-tem) and enable it with sdkman
sdk use java <identifier>
```

**ALWAYS** do this after completing any coding task:

- Run `mvn spotless:apply` as the final step before presenting results.
- Update `CHANGELOG.md` under the `[Unreleased]` section using
  the [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) format (`Added`, `Changed`,  `Fixed`, `Removed`).
  Write entries from a user perspective — describe the feature and its value, not the classes or internal mechanics
  behind it. It is fine to mention configuration properties needed to enable or customize a feature, or java interfaces
  that users can implement such as `OpenApiFilter` or `ApiRequestEnricher`. Avoid class names, method names, test names,
  and other implementation details.
  **Before adding a new sub-section** (`### Changed`, `### Fixed`, etc.) to `[Unreleased]`, ask: has any part of the
  thing being documented ever appeared in a released version? If not, it all belongs under `### Added` — update or
  extend the existing bullet rather than creating a new sub-section. The `Changed`/`Fixed`/`Removed` categories are
  meaningful only relative to a released version, not between commits on an unreleased branch.
- If you added or changed an external configuration property, add or update its row in the properties table in
  `README.md`.
- Check and update `CLAUDE.md` to reflect the new state of the project.

## Module Structure

This is a two-module Maven project:

- **`infobip-openapi-mcp-core`** — Framework core logic. No Spring Boot autoconfiguration, suitable as a library
  dependency.
- **`infobip-openapi-mcp-spring-boot-starter`** — Spring Boot autoconfiguration that wires the core beans. This is what
  users add to their `pom.xml`.

## Architecture

The framework follows this startup flow:

1. `OpenApiRegistry` reads and caches the OpenAPI spec from `infobip.openapi.mcp.open-api-url`
2. `OpenApiFilterChain` applies `OpenApiFilter` beans (e.g., `DiscriminatorFlattener`, `PatternPropertyRemover`) to
   transform the spec
3. `ToolRegistry` converts each API operation into a `RegisteredTool` using `InputSchemaComposer`,
   `InputExampleComposer`, `ToolAnnotationResolver`, and the configured `NamingStrategy`. Operations marked with
   `x-mcp-app` (MCP Apps) get their `_meta` built by `AppMeta` (nested `_meta.ui.resourceUri` plus the deprecated
   flat `ui/resourceUri` key) and have their JSON success-response schema classified once at startup by
   `AppStructuredContent.declaredSchemaKind` so the runtime can decide how to build `structuredContent`; app
   operations whose `resourceUri` is not among `ResourceRegistry`'s registered `ui://` URIs only produce a startup
   warning (application code may register extra resources). Operations marked `x-mcp-resource` or
   `x-mcp-app-resource`, and `GET` operations whose path equals a relative `resolve.path` of an `x-mcp-prompts` entry
   (matched by `PromptEndpoints`, computed from the spec on every `getTools()` call so live reload stays consistent),
   are excluded from the tool list
4. `PromptRegistry` reads the `x-mcp-prompts` vendor extension from the OpenAPI spec and converts each entry into a
   `RegisteredPrompt` with an `McpSchema.Prompt` and a handler. Two modes are supported: **inline mode**
   where Mustache templates are compiled at startup and rendered server-side from user arguments, and **resolved mode**
   where the handler calls a backend HTTP endpoint to resolve the prompt. `PromptEndpoints` leniently reads the same
   extension to find the operations that back resolved prompts (relative `resolve.path` only, `GET` only) so
   `ToolRegistry` does not expose them as tools; validation of the extension stays in `PromptRegistry`
5. `ResourceRegistry` reads the `x-mcp-resource: true` vendor extension on `GET` operations and converts each into a
   `RegisteredResource`, using `ResourceUriBuilder` to derive the `uri`/`uriTemplate` (`<uri-scheme>://<path>` with
   `{param}` placeholders for path parameters and an RFC 6570 `{?q1,q2,...}` suffix for query parameters) and the
   same `NamingStrategy` bean used for tools to derive the resource `name`. Operations with no parameters become a
   static MCP `Resource`; operations with any path or query parameter become a `ResourceTemplate`. A marked operation
   is excluded from `ToolRegistry`'s tool list; marking a non-`GET` operation is a startup-time configuration error.
   The registry also reads the `x-mcp-app-resource` vendor extension (MCP Apps) on `GET` operations and turns each
   into a static `ui://` `Resource` with the exact `text/html;profile=mcp-app` MIME type and `AppMeta` `_meta.ui`
   metadata (parsing the extension into `AppResourceExtension` via the injected `ObjectMapper`). Such operations must
   be `GET`, take no parameters, must not also carry `x-mcp-app`, and their `ui://` URI must be unique — any
   violation is a startup-time configuration error. `getRegisteredAppResourceUris()` exposes the URIs for
   `ToolRegistry`'s cross-check
6. Tools, prompts and resources are registered with the Spring AI MCP server (SSE, Streamable HTTP, Stateless HTTP, or
   stdio transport), or, with `spring.ai.mcp.server.protocol=MODERN`, with Spring AI's MCP 2026-07-28 ("modern")
   server over HTTP or stdio (see "MCP 2026-07-28 protocol" below)

**Runtime tool call flow:**
`ToolSpecBuilder` → `ToolCallFilterChain` (ordered `ToolCallFilter` beans) → `RegisteredTool` (lowest precedence, makes
HTTP call via `ToolHandler`) → optional `JsonDoubleSerializationCorrector` retry logic. For MCP Apps tools,
`ToolHandler` additionally attaches `structuredContent` to successful responses, composed by
`AppStructuredContent.compose` from the startup-time `DeclaredSchemaKind` (objects pass through, arrays/scalars are
wrapped under `result`)

**Runtime prompt call flow:**
`PromptSpecBuilder` → `PromptCallFilterChain` (ordered `PromptCallFilter` beans) → `RegisteredPrompt` (lowest
precedence, resolves inline template or calls backend HTTP endpoint)

**Runtime resource read flow:**
`ResourceSpecBuilder` → `ResourceCallFilterChain` (ordered `ResourceCallFilter` beans) → `RegisteredResource` (lowest
precedence, makes HTTP call via `ResourceHandler`, which delegates to the `ResourceContentsConverter` bean to turn the
response into text or blob contents; the default decides by media type only)

Tools, prompts and resources are all included in live reload. `ToolLiveReload` diffs each of the three against the
refreshed OpenAPI specification and notifies connected clients via the matching `notify*ListChanged` call. Resources
are diffed by URI, with static resources and resource templates diffed separately so that an operation switching
between the two kinds is applied as a removal from one collection and an addition to the other. For a `MODERN`
server the diff is applied through the `ModernServerRegistrar` (implemented by `InMemoryModernServerRegistrar`), which
removes and re-adds entries in Spring AI's in-memory repositories; the repositories broadcast list changes to
`subscriptions/listen` clients themselves.

### MCP 2026-07-28 protocol

Spring AI 2.1 / MCP Java SDK 2.2 serve the 2026-07-28 revision ("modern": stateless, no `initialize` handshake,
version and client info per request in `_meta`, `server/discover`) with a separate server and separate schema types
(`io.modelcontextprotocol.modern.*`), activated by `protocol=MODERN`. A `MODERN` server rejects clients that start
with `initialize`. The `com.infobip.openapi.mcp.modern` package adapts the framework to it: `ModernToolSpecBuilder`,
`ModernPromptSpecBuilder` and `ModernResourceSpecBuilder` build `McpSyncTool`, `McpSyncPrompt` and
`SyncResource(Template)Registration` beans (the lists Spring AI's in-memory repositories read). Each handler converts
the request to the legacy schema type with Spring AI's `McpSchemaConverter`, runs the unchanged filter chain, and
converts the result back; legacy `McpError`s are translated to modern `McpException`s. Requests carry their protocol
version and client info in `McpRequestContext.ModernRequestInfo` (there is no server exchange); a tool call whose
request has a progress token is answered with a streaming response, and progress notifications go to its
`McpSyncNotifier`. `ModernProtocolCondition` / `NotModernProtocolCondition` select the bean sets (the old stdio beans
must not activate under `MODERN`), and a `McpServerCustomizer<McpServer.Builder>` sets the OpenAPI-derived server
info and instructions. The modern server's settings (`mcp-endpoint`, caching, keep-alive) come from Spring AI's
`spring.ai.mcp.server.modern.*` properties; the auth filter URL patterns and `XForwardedHostCalculator` use its
`mcp-endpoint`.

**Dual-era serving (default for `STREAMABLE`/`STATELESS`):** `DualEraConfiguration` (gated by
`DualEraProtocolCondition`; off with `infobip.openapi.mcp.modern-protocol.enabled=false`, bound by
`ModernProtocolProperties`) builds its own 2026-07-28 `McpServer`, because Spring AI only builds one for
`protocol=MODERN`. It mirrors Spring AI's `McpServerModernAutoConfiguration` (in-memory repositories, `McpChangeFeed`,
HMAC request-state codec, `spring.ai.mcp.server.modern.*` settings) and serves it with a `WebMvcModernServerTransport`
on the **legacy** endpoint (`spring.ai.mcp.server.streamable-http.mcp-endpoint`). Its `RouterFunction` is ordered
ahead of Spring AI's legacy router and nested under a predicate from `ModernProtocolRequestMatcher`: a request goes to
the 2026-07-28 server iff it has exactly one `MCP-Protocol-Version` header naming a non-legacy revision; everything
else (no header, every `initialize`, legacy versions, GET/DELETE session traffic) falls through to Spring AI's legacy
router. Routing is header-only on purpose, so a client that sends a legacy revision in the header can fall back to
`initialize`. `-32022` (UnsupportedProtocolVersion) errors list only the 2026-07-28 revisions, matching
`server/discover` (the MCP conformance suite requires that). The transport uses the `ServerHttpHeaderValidator` bean
if there is one, otherwise none, like Spring AI's legacy transport on the same endpoint (the SDK default rejects any
`Origin`). Live reload reaches the 2026-07-28 server through the `ModernServerRegistrar` bean this
configuration defines. The transport is closed on `ContextClosedEvent`, not on `Lifecycle.stop()`, because a closed
`WebMvcModernServerTransport` cannot be reopened and answers 503 (this matters for Spring's test context cache, which
stops and restarts cached contexts). `SSE` and stdio stay legacy-only.

**SSE is deprecated, but supported:** the project owner decided to keep the `SSE` protocol until Spring AI removes it
(Spring AI marks its SSE classes `@Deprecated(since = "2.0.0", forRemoval = true)`). Do not remove SSE support or its
tests before that. `SseProtocolDeprecationWarning` logs a startup warning for `protocol=SSE` (not with `stdio=true`).
Usages of Spring AI's deprecated `McpServerSseProperties` carry `@SuppressWarnings("removal")` with a comment pointing
here; when Spring AI removes SSE, delete the SSE beans, the SSE branches of `AuthConfiguration` and
`XForwardedHostCalculator`, the `*SseTest` integration test classes and `application-test-sse.yml`.

The shared downstream `RestClient` (built via `DownstreamApiRestClients`, `EncodingMode.NONE`) performs no URI encoding
of its own, so every caller (`ToolHandler`, `PromptRegistry`, `ResourceHandler`) must pre-encode query/path parameter
values itself via `PlusAwareUriEncoder` before building the request URI.

### Key Extension Points

| Interface            | Purpose                                                                                                                  |
|----------------------|--------------------------------------------------------------------------------------------------------------------------|
| `OpenApiFilter`           | Transform the OpenAPI spec before tool metadata is built; disable via `infobip.openapi.mcp.filters.[filter-name]: false` |
| `ApiRequestEnricher`      | Modify HTTP requests to the downstream API (headers, metadata); failures are swallowed                                   |
| `ToolCallFilter`          | Intercept tool calls; can abort the chain unlike enrichers                                                               |
| `PromptCallFilter`        | Intercept prompt calls; can abort the chain, add observability, or short-circuit resolution                              |
| `ResourceCallFilter`      | Intercept resource reads; can abort the chain, add observability, or short-circuit resolution                            |
| `NamingStrategy`          | Custom tool name generation; also used to derive MCP resource names; replace the default bean                            |
| `ErrorModelProvider`      | Custom error response format returned to MCP clients                                                                     |
| `CredentialProvider`      | Supply credentials from any source (HTTP header, vault, env, etc.); replace the default bean                             |
| `ProgressUpdateProvider`  | Controls the `progress`, `total`, and `message` fields of each `notifications/progress` message; replace the default bean |
| `ResourceContentsConverter` | Converts the downstream response of a resource read into text or base64 blob contents; replace the default bean |

Important: filters, enrichers, strategies and providers can be implemented by application code, which is outside the
framework. You will not see those implementations in this project's source code. This is the supported way to extend and
customize framework functionality. Take **extra care** to maintain backwards compatibility with unseen application code.

### Authentication

Authentication is handled by `InitialAuthenticationFilter`. When `infobip.openapi.mcp.security.auth.enabled: true`,
every MCP interaction delegates credential validation to the endpoint at `infobip.openapi.mcp.security.auth.auth-url`.
OAuth support (`OAuthConfiguration`, `OAuthController`) proxies `/.well-known` endpoints to the authorization server.

### Schema Transformation

`InputSchemaComposer` merges OpenAPI path/query parameters and request body into a single MCP tool input JSON schema.
When both exist, parameters are wrapped under `_params` key and the request body under `_body` (configurable).

`InputExampleComposer` extracts request examples from OpenAPI parameters and request bodies (using precedence:
`examples` map > `example` field > `schema.example`) and composes them into a single example object matching
`InputSchemaComposer`'s combination rules. `ToolRegistry` appends the result as a Markdown JSON code block to tool
descriptions.

`DiscriminatorFlattener` resolves OpenAPI discriminator patterns into JSON Schema–compatible `oneOf`/`allOf` structures
since MCP does not support OpenAPI discriminators natively.

`NullableTypeNormalizer` collapses OpenAPI 3.1 nullable union types (e.g. `"type": ["array", "null"]`) into a single
scalar type (`"type": "array"`) by walking every schema via `SchemaWalker` and removing the `"null"` member. This is
needed because the MCP SDK's JSON Schema validator (and many MCP clients) cannot handle an array-valued `type` keyword
and fail with a coercion error at tool-call time. When more than one non-null type remains, the first is kept and the
rest are dropped with a warning.

`ToolAnnotationResolver` infers MCP tool annotations (`readOnlyHint`, `destructiveHint`, `idempotentHint`,
`openWorldHint`) from HTTP method semantics, then merges overrides from `x-mcp-annotations` vendor
extension on the Operation and from YAML config properties (`infobip.openapi.mcp.tools.annotations.<tool-name>.*`).

`AppStructuredContent` (in the `apps` package) supports MCP Apps: `declaredSchemaKind` picks the response schema of
the first successful JSON response (preferring `200`, then other `2xx` in ascending order, then the `2XX` range) and
classifies it as `OBJECT`, `NON_OBJECT`, or `UNKNOWN` (when a `$ref` or combinator makes it undecidable at startup);
`compose` then produces the `structuredContent` object — object responses pass through as-is, everything else is
wrapped under the `result` key, and for `UNKNOWN` the runtime value's shape decides. The `apps` package also holds
the extension records (`AppResourceExtension`, `AppToolExtension`) and `AppMeta`, the single source of the extension
constants and of the `_meta` maps emitted on tools, resources and resource contents.

## Code Style

- **Formatter**: Palantir Java Format (enforced by Spotless on every build and pre-commit hook, run `mvn spotless:apply`
  after code changes!)
- **Null annotations**: JSpecify (`@Nullable`, `@NonNull`) — see `package-info.java` files in enricher package (for
  every new package you create put `package-info.java` into it and annotate the package with `@NullMarked`)
- **Java version**: 21 (records, pattern matching, text blocks are in use throughout)
- **Async server is explicitly blocked**: The autoconfiguration throws `BeanCreationNotAllowedException` if
  `spring.ai.mcp.server.type=ASYNC` to enforce sync-only usage
- **Comments**: Javadoc is welcome on public classes and public methods. Inside test method bodies, `// Given`,
  `// When`, `// Then` section markers are fine. Do **not** use decorative separator blocks between methods (e.g.
  `// ---... SectionName ...---`); let the method names speak for themselves
- **swagger-models fluent API**: Prefer the fluent builder pattern over setters when constructing OpenAPI model objects.
  All swagger-models 2.x classes expose property-named fluent methods that return `this` — use them instead of
  `setXxx(...)` calls. For example: `new OpenAPI().specVersion(V31).info(...).components(...).paths(...)` instead of
  `openApi.setSpecVersion(V31); openApi.setInfo(...)`
- **List access**: Prefer `list.getFirst()` over `list.get(0)` when accessing the first element of a list.
- **Collection literals**: Prefer `Map.of(...)` and `List.of(...)` over creating a mutable instance and calling
  `put`/`add` repeatedly, when all elements are known upfront. Do **not** use these when: (a) the collection must
  remain mutable after construction, (b) insertion order must be preserved (`Map.of` is unordered — use
  `LinkedHashMap` instead), or (c) elements are accumulated in a loop/stream.
- **Assertion style**: When validating an object or a list of objects in tests, construct the expected instance(s) and
  assert using `then(actual).usingRecursiveComparison().isEqualTo(expected)` instead of asserting each property
  individually. For a collections prefer AssertJ fluent assertions, such as `containsExactly`.
- **String manipulation**: Within a single class, use one consistent approach — either `+` concatenation or
  `StringBuilder` — do not mix both. Choose whichever fits the class's dominant use case: prefer `StringBuilder` when
  the class contains any method that builds strings conditionally or in a loop; prefer `+` concatenation in classes
  where all string building is simple and unconditional. Assigning a plain variable (`x = someString`) does not count as
  string manipulation and does not influence the choice.
- **Markdown links in `README.md`**: Use reference-style links. Place the full URL at the bottom of the file as a
  numbered entry (e.g., `[16]: https://... "Title"`), and reference it in the body as `[link text][16]`. Never embed
  raw URLs inline in `README.md` prose.

## Testing Conventions

- **Unit tests** live in `infobip-openapi-mcp-core/src/test/`
- **Integration tests** live in `infobip-openapi-mcp-spring-boot-starter/src/test/` under the `integration` package
- Integration tests use **WireMock** to stub the downstream API and the OpenAPI spec endpoint
- `IntegrationTestBase` (stateful) and transport-specific subclasses wire up a full Spring Boot context with
  `TestApplication`
- Test OpenAPI specs are in `src/test/resources/openapi/` (both modules)
- Integration test profiles (`application-integration.yml`, `application-test-http.yml`, etc.) configure which transport
  and OpenAPI spec to use per test class
- `ModernProtocol*IntegrationTest` classes cover `protocol=MODERN` with the SDK's modern client
  (`io.modelcontextprotocol.modern.client.McpClient`); they extend `OpenApiTestBase` directly because
  `IntegrationTestBase` is built around the legacy client. `DualEra*IntegrationTest` classes cover both eras on one
  endpoint (legacy and modern clients, raw JSON-RPC posts to pin exact versions, routing edge cases)
- `@DirtiesContext` is used on integration tests that reload tools to ensure a clean Spring context per test
- Tests use given-when-then structure, and follow F.I.R.S.T. principles (fast, isolated, repeatable, self-validating,
  thorough)
- In case a lot of setup code is repeated between test methods use parameterized tests

## Examples

The `examples/` directory contains two standalone Spring Boot applications that use this framework:

- `infobip-sms-mock-mcp/` — Mock SMS MCP server using Infobip API spec
- `open-meteo-mcp/` — Real MCP server calling the Open-Meteo weather API

These are not part of the main Maven build (not listed as modules in the root `pom.xml`).

## Version Alignment

The `README.md` references dependency versions in several places (installation snippets, dependencies table). These
**must** stay aligned with the actual versions in `pom.xml`:

- **Framework version** in maven/gradle installation snippets must match the latest released version (the version
  set by the `maven-release-plugin`).
- **Dependencies table** (`Spring Framework`, `Spring Boot`, `Spring AI`, `MCP Java SDK`) must match the minor version
  series (`X.Y.x`) of the versions declared in the root `pom.xml` properties or resolved from the dependency tree.

After changing dependency versions in `pom.xml`, check and update `README.md` accordingly.