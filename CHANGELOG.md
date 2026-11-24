# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- Optional API-driven authentication mode (`infobip.openapi.mcp.security.auth.mode: PARTIAL_AUTH_CLAUDE_COMPATIBLE`) that lets a server
  accept unauthenticated access and turn backing-API `401`/`403` responses into MCP authorization challenges, enabling
  MCP servers where only some operations require login. In this mode no upfront credential validation happens (the
  `auth-url` property is no longer required), public operations work for anonymous clients, and a tool call the API
  rejects with `401`/`403` produces an HTTP challenge that triggers the client's login flow. Response remapping into
  challenges currently applies to the STATELESS transport protocol only.
- Mixed-authentication variant `PARTIAL_AUTH_OPENAI_COMPATIBLE` of the API-driven mode, for hosts such as the ChatGPT connectors that
  read authorization hints from the MCP layer instead of acting on HTTP challenges. The backing API still decides per
  tool call and `auth-url` is never consulted, but on `401`/`403` the tool result itself carries the signal: an `isError`
  result with the API's own error body, plus the RFC 6750 challenge under `_meta["mcp/www_authenticate"]`, while each
  tool advertises its authentication options through `_meta.securitySchemes` in `tools/list`, resolved per operation
  from the specification's own security declarations: `noauth` only where the operation is declared public, `oauth2`
  carrying the operation's own scopes (plus mandatory scopes) where it references an OAuth2 or OpenID Connect scheme.
  Because the signal rides on the MCP result, the mode works on every HTTP
  transport; it never produces an HTTP challenge, so hosts that trigger login only from transport-level `401`s (e.g.
  Claude) are not triggered — the mode is a per-deployment choice.
- Per-request challenge plane selection `PARTIAL_AUTH_AUTODETECT`, for deployments serving both kinds of host at once.
  The authorization decision stays with the backing API as in the other partial-authentication modes; per failed call
  the delivery plane is chosen from `security.auth.client-hints` rules matched against the client's HTTP `User-Agent`
  and its MCP `initialize` client name, extended by built-in patterns for well-known hosts (Claude-family clients get
  the HTTP challenge plane, OpenAI clients the in-band one), with `default-challenge-plane` (default `IN_META`) for
  unmatched clients. HTTP-plane requests behave like `PARTIAL_AUTH_CLAUDE_COMPATIBLE` (STATELESS only; elsewhere they
  fall back to in-band), in-band requests like `PARTIAL_AUTH_OPENAI_COMPATIBLE`, including the per-operation
  `securitySchemes` advertisement. The routing is a UX decision, not a security control.

## 1.1.2

### Fixed

- Fixed the value of `bearer_methods_supported` property returned by `/.well-known/oauth-protected-resource` endpoint.
  It now has value of `["header"]`.
- Upgraded the patch version of multiple dependencies, including `spring-ai-bom` to `2.0.3` and  
  `spring-boot-dependencies` to `4.1.3`.

## 1.1.1

### Fixed

- API operations that back a backend-resolved prompt (the `GET` endpoint named in the prompt's `resolve.path`) are no
  longer also exposed as MCP tools, so each is listed once, as a prompt. Clients may notice these tools disappearing
  from `tools/list`.

## 1.1.0

### Added

- MCP Apps support (the `io.modelcontextprotocol/ui` extension, SEP-1865), enabling tools to declare interactive HTML
  UIs that MCP Apps-capable hosts render inline with the tool's results. A `GET` operation whose response is an HTML
  document can be marked with the `x-mcp-app-resource` vendor extension to expose it as a UI resource: it is listed
  under its `ui://` URI with the exact `text/html;profile=mcp-app` media type, and reads return the HTML document
  together with its declared UI metadata — CSP origins (`connectDomains`, `resourceDomains`, `frameDomains`,
  `baseUriDomains`) that tell the host which services the UI may contact, browser permissions (`camera`,
  `microphone`, `geolocation`, `clipboardWrite`), a sandbox `domain`, and a `prefersBorder` preference. The shorthand
  `x-mcp-app-resource: true` uses defaults. A tool is linked to such a UI with the `x-mcp-app` vendor extension by
  referencing its `resourceUri`, optionally restricting result `visibility` to `model` and/or `app`; the link is
  published in the tool's `_meta` in both the nested and the deprecated flat form, so old and new hosts can find it.
  In addition to the usual text content (kept as a fallback for clients without MCP Apps support), successful calls
  of linked tools also return `structuredContent` — a JSON object the rendered UI can read — matching the declared
  JSON response schema: objects pass through as-is, while arrays and scalars are wrapped under a `result` key. The
  open-meteo-mcp example demonstrates the whole flow, including serving the UI document from the application itself
  with a `ResourceCallFilter`.

## 1.0.4

### Fixed

- Tools backed by `PATCH` operations no longer fail with an `Invalid HTTP method: PATCH` error when called.

### Changed

- Calls to the downstream API (tool calls, resolved-mode prompts and resource reads), to the authentication
  validation endpoint and to the OAuth authorization server (`/.well-known` discovery) now use the JDK HTTP client
  (`java.net.http.HttpClient`) instead of a client built on Java's `HttpURLConnection`. To change the HTTP client used 
  by the framework you can override the individual `RestClient` Spring beans. Effects of the switch:
  - Calls to HTTPS backends can now be made over HTTP/2 when the backend supports it. Previously only HTTP/1.1 was
    used.
  - Redirects are still followed for `GET` requests only, and the connect and read timeouts are applied as before.
  - Downstream API request bodies are sent with a `Content-Length` header rather than chunked transfer encoding, and
    downstream API responses are read fully into memory before being processed.
  - Request headers that the JDK HTTP client reserves for itself (such as `Host`, `Connection` and `Content-Length`)
    can no longer be set by an `ApiRequestEnricher`.

## 1.0.3

### Changed

- Jackson 2 upgraded to 2.21.7 and Jackson 3 to 3.1.7, ahead of upstream BOM releases.
  Dependencies are now managed via Jackson BOMs for consistency across all Jackson modules.
- Spring Boot upgraded to 4.1.1.

### Fixed

- Query and path parameter values containing a literal `+` character, for example, date-times with
  a `+HH:mm` timezone offset such as `2026-09-25T12:00:00.000+03:00`, are now correctly
  percent-encoded (`%2B`) before being sent to the downstream API. Previously the `+` was passed
  through unencoded, which many APIs interpret as a space, silently corrupting the value. This
  applies to tool call parameters, resolved-mode prompt arguments, and resource reads.
- Tomcat embed libraries upgraded to 11.0.26 to remediate CVE-2026-68525, CVE-2026-65905, and
  CVE-2026-65182. This override will be removed once Spring Boot picks up the new Tomcat version.

## 1.0.2

### Added

- MCP Resources support via the `x-mcp-resource: true` vendor extension on a `GET` OpenAPI operation. Marking an
  operation this way exposes it as an MCP `Resource` (for parameter-less operations) or a `ResourceTemplate` (for
  operations with path and/or query parameters), instead of registering it as a tool. The resource's `uri`/
  `uriTemplate`, `name`, `title`, `description`, and `mimeType` are all derived automatically from the OpenAPI
  operation; the `mimeType` is taken from the first successful (`2xx`) response declaring content, preferring `200`.
  Responses with a textual media type (`text/*`, JSON, XML, YAML, JavaScript, or any media type declaring a
  `charset`) are returned as text resource contents, while any other media type (images, PDFs, etc.) is returned as
  base64 encoded blob contents. This conversion can be customized by registering a `ResourceContentsConverter` bean,
  for example to treat vendor specific media types as text. The URI scheme used to build resource URIs defaults to `api` and can be customized with the
  `infobip.openapi.mcp.resources.uri-scheme` property. Resources are included in live reload — when the OpenAPI
  specification changes, resource additions, removals and definition changes are applied and connected MCP clients
  are notified. Parameters declared on the OpenAPI Path Item are inherited by the operation when building resource
  URIs, with operation level parameters overriding inherited ones of the same name. When a resource is read, only
  query parameters declared on the operation are forwarded to the downstream API — undeclared ones are dropped and
  logged, so clients cannot inject arbitrary query parameters into the backend call. Query parameter values are
  decoded as URI components (a literal `+` is preserved, not turned into a space) and safely re-encoded when
  forwarded. Resource reads can be
  intercepted by implementing `ResourceCallFilter`. Resource reads are observable via Micrometer metrics:
  `com.infobip.openapi.resource.call` (counter), `com.infobip.openapi.resource.call.duration` (timer),
  `com.infobip.openapi.resource.read.call` (counter), and `com.infobip.openapi.resource.read.call.duration` (timer).

## 1.0.1

### Added

- OpenAPI 3.1 nullable parameters and properties (declared as a union type such as `["array", "null"]`) are now
  automatically normalized to a single scalar type so that tools relying on these parameters can be called without
  validation errors. Previously, calling such a tool could fail because many MCP clients cannot validate an
  array-valued `type`. This normalization is enabled by default and can be turned off with
  `infobip.openapi.mcp.filters.NullableTypeNormalizer: false`.

## 1.0.0

### Changed

- Upgraded to **Spring Boot 4.1.0** and **Spring AI 2.0.0**, bringing Spring Framework 7, Jakarta EE 11,
  Jackson 3 (via the `tools.jackson` package namespace), and MCP Java SDK 2.0.0.
  Key behavioral changes from these upgrades:
  - Jackson 3 uses the `tools.jackson` package namespace; `JsonProcessingException` is now unchecked
    (`JacksonException` extends `RuntimeException`).
  - MCP SDK 2.0.0 validates tool arguments against the tool's JSON schema before invoking the handler;
    invalid arguments produce a `CallToolResult` with `isError=true` instead of calling the handler.
    In practice, this means MCP clients must now send all required properties — for example, operations
    with both parameters and a request body require both `_params` and `_body` keys to be present.
  - `McpSchema.CallToolResult` no longer has a `(String, boolean)` convenience constructor; the builder
    API (`McpSchema.CallToolResult.builder().content(...).isError(...).build()`) must be used.
  - `McpSchema.Tool.inputSchema()` now returns `Map<String, Object>` instead of `McpSchema.JsonSchema`.
  - Spring Boot 4 requires `spring-boot-resttestclient` and `spring-boot-restclient` as explicit test
    dependencies when using `TestRestTemplate`; add `@AutoConfigureTestRestTemplate` to test classes.
  - `TestRestTemplate` moved to the `org.springframework.boot.resttestclient` package.
  - `HttpStatus.UNPROCESSABLE_ENTITY` reason phrase changed from "Unprocessable Entity" to
    "Unprocessable Content".

## 0.1.17

### Fixed

- Tool calls with a JSON object as a query parameter value (OpenAPI `form` style, `explode: true`) now send one query parameter per object property (e.g. `{"R":100,"G":200,"B":150}` becomes `R=100&G=200&B=150`) instead of failing with a URI expansion error.
- Tool calls with a JSON object as a header parameter value (OpenAPI `simple` style, `explode: false`) now send comma-separated property/value pairs (e.g. `{"R":100,"G":200,"B":150}` becomes `R,100,G,200,B,150`) instead of an invalid header value.
- Tool calls with a JSON object as a cookie parameter value now send one cookie per object property, named after the property (e.g. `{"R":100,"G":200,"B":150}` becomes cookies `R=100`, `G=200`, `B=150`) instead of an invalid cookie value. The OpenAPI specification leaves object serialization undefined for `form` style cookies with `explode: true`; this mirrors query parameter handling for consistency.

## 0.1.16

### Added

- MCP prompt support via the `x-mcp-prompts` vendor extension on the root OpenAPI object. Prompts
  are defined as an array of objects, each with a `name`, `description`, and `arguments` list.
  Two resolution modes are available:
  - **Static templates** — prompts with inline `messages` containing Mustache `{{placeholder}}`
    templates that are rendered server-side from user-supplied arguments. No backend call needed.
    Missing required arguments fail the request; missing optional arguments render as empty strings.
  - **Backend resolution** — prompts with a `resolve` block that delegates to a backend HTTP
    endpoint. Arguments are forwarded as query parameters for `GET` or as a JSON body for `POST`.
    Credentials are forwarded using the configured `CredentialProvider`.
  
  Prompts are discoverable by clients via `listPrompts` and invocable via `getPrompt`. Live
  reload detects prompt additions and removals automatically.
  
  Prompt calls can be intercepted using the `PromptCallFilter` chain-of-responsibility pattern,
  mirroring the `ToolCallFilter` API. Register Spring beans implementing `PromptCallFilter` to
  add observability, authorization, caching, or other cross-cutting concerns to prompt resolution.
  
  Prompt call metrics are emitted via Micrometer when a `MeterRegistry` bean is available:
  `com.infobip.openapi.prompt.call` (counter), `com.infobip.openapi.prompt.call.duration` (timer),
  and for backend-resolved prompts `com.infobip.openapi.prompt.resolve.call` (counter) and
  `com.infobip.openapi.prompt.resolve.call.duration` (timer).
- `PromptExecutionException` with typed MCP error codes: `INVALID_PARAMS` for missing required
  arguments, `INTERNAL_ERROR` for backend resolution failures.
- `PromptResolveConfig` path validation: the `resolve.path` must be non-blank and either a
  relative path starting with `/` or an absolute URL starting with `http://` or `https://`.
- `PromptResolveResponse` response validation: the backend must return at least one message,
  each with a non-null role and non-blank content.

## 0.1.15

### Changed

- Bumped dependencies: Jackson 2.21.3, Spring AI 1.1.6, Spring Boot 3.5.14, and others.

## 0.1.14

### Added

- Progress notifications for long-running tool calls. While an HTTP API call is in progress, the server sends periodic
  `notifications/progress` messages to MCP clients that request them (via `_meta.progressToken`). Only works with
  stateful MCP servers. You can disable it by setting `infobip.openapi.mcp.progress-notifications-enabled: false`.
  Notification content can be customized by implementing a Spring bean of type `ProgressUpdateProvider`.

### Changed

- `McpRequestContext` now stores the MCP server exchange and tool request directly, deriving session 
  ID, client info, tool name, and the progress notification consumer on demand via accessor methods.

## 0.1.13

### Changed

- Bumped dependencies: Jackson 2.21.2, Spring AI 1.1.4, Spring Boot 3.5.13.

### Added

- New `CredentialProvider` extension point that controls how credentials are sourced for
  outgoing API requests and authentication validation. The default implementation reads the
  `Authorization` header from the incoming HTTP request. Library consumers can replace this bean
  to supply credentials from any source — token vaults, secrets managers, environment variables,
  and so on.

## 0.1.12

### Changed

- Live reload now refreshes the MCP server description (instructions) from the updated OpenAPI spec.

## 0.1.11

### Bugfix

- Reverted the changes that removed the jaxb dependency in 0.1.10 release.

### Dependency Updates

- Upgraded Spring AI to version 1.1.3.
- Upgraded workflow dependencies to the latest versions using Node.js 24.

## 0.1.10

### Added

- MCP tool annotations (`readOnlyHint`, `destructiveHint`, `idempotentHint`, `openWorldHint`) are now automatically inferred from the HTTP method of each API operation and included in tool metadata. Sensible defaults are applied (e.g., GET tools are marked as read-only and idempotent, DELETE tools as destructive). Annotations can be overridden per-operation using the `x-mcp-annotations` vendor extension on the OpenAPI Operation object, or globally per tool name using `infobip.openapi.mcp.tools.annotations.<tool-name>.*` configuration properties. Override precedence is: HTTP method defaults < vendor extension < YAML properties.

### Changed

- Improve test reliability
 
### Removed

- Remove explicit jaxb dependency, it is a compile dependency inside of swagger-parser

## 0.1.9

### Added

- Tool descriptions can now include request examples rendered as Markdown JSON code blocks, helping LLMs understand how to call the tool. When a request body defines multiple named examples (via the `examples` map), all variants are rendered — each with an optional heading derived from the example's `summary` and an optional description paragraph. The feature is controlled by `infobip.openapi.mcp.tools.examples-mode`, which accepts three values: `SKIP` (default, no examples), `ALL` (all examples from the spec), or `ANNOTATED` (only examples annotated with `x-mcp-example: true` on the OpenAPI `Example` Object — ideal for selectively surfacing the most relevant examples without cluttering tool descriptions).

## 0.1.8

### Added

- Configuration for working with Claude Code on the project.

### Changed

- Upgraded versions of dependencies (notably: Spring AI from `1.1.0` to `1.1.2`, and Jackson from `2.19.4` to `2.21.1`)

## 0.1.7

### Changed

- Live reload now also refreshes the scopes.

## 0.1.6

### Changed

- Live reload now terminates the retry loop early on the first successful reload, regardless of whether tools changed. Retries only occur on failure.
- Live reload retry delay changed from fixed 1-second to exponential backoff between attempts.
- Live reload skips OpenAPI filtering and resolution when the specification version has not changed, avoiding unnecessary processing.

## 0.1.5

### Added

- Live reload feature for automatic OpenAPI specification refresh at runtime with client notifications on tool changes.
- Prometheus metrics for live reload: `com.infobip.openapi.live_reload.executions` and `com.infobip.openapi.live_reload.duration`.
- Configuration properties for live reload: `enabled`, `cron-expression`, and `max-retries`.e

## 0.1.4

### Added

- A new step in the release workflow that automatically updates references to framework version in `README.md`
- `./examples/infobip-sms-mock-mcp` project that demonstrates the recently introduced mock tool mode.
- Enhanced discriminator flattening to detect and skip duplicate discriminator properties in allOf schemas. When multiple schemas define the same discriminator property, only the first occurrence is adjusted
  and subsequent schemas are skipped. Warning logs now include the number of properties in skipped schemas to help identify potential data loss.

### Changed

- Upgraded framework version in the open-meteo-mcp example to the latest release.
- Updated `infobip.openapi.mcp.api-base-url` to accept either absolute URLs or 0-indexed integer values to select the appropriate server from OpenAPI specification.
- Discriminator flattening now replaces adjusted schema descriptions with discriminator property values when the original description matches the parent schema description. This is common in OpenAPI specifications generated from code where polymorphic types share the same base description.
- Removed default values from discriminator properties during discriminator flattening. The discriminator property values are required and should be explicitly provided rather than populated by defaults.

### Fixed

- Removed discriminators from adjusted schemas during discriminator flattening. Once a schema is adjusted to support only a single enum value, the discriminator becomes obsolete. Removed visited schema tracking that was causing discriminator leakage.

## 0.1.3

### Added

- `./examples` directory with a demo app that exposes [Open-Meteo API](https://open-meteo.com/en/docs) as MCP server.
- Added SonarQube Maven plugin (version 5.5.0.6356) for code quality analysis.
- Introduced the `com.infobip.openapi.mcp.openapi.tool.ToolCallFilter` abstraction for customizing tool call behavior.
- Added mock mode in which MCP server responds to tool calls by returning mocks based on examples from OpenAPI spec.

### Fixed

- Updated documentation of `infobip.openapi.mcp.tools.naming.strategy` parameter to correctly document default value is `SANITIZED_OPERATION_ID`.

## 0.1.2

### Added

- Added scope challenge handling to be in compliance with MCP 2025-11-25 authorization specification, section [10.1](https://modelcontextprotocol.io/specification/2025-11-25/basic/authorization#runtime-insufficient-scope-errors).

### Changed

- Changed `infobip.openapi.mcp.security.auth.oauth.scope-discovery.enabled` to `true` by default.

## 0.1.1

### Added

- Added pom metadata required for public maven release

## 0.1.0

### Added

- Mapping OpenAPI specification to MCP tools
  - Multiple tool naming strategies (OperationId, SanitizedOperationId, Endpoint) with length trimming support
  - OpenAPI filter system for programmatic specification customization
  - Discriminator resolution for polymorphic models to ensure JSON Schema compatibility
- Translating MCP tool calls to API requests
  - OpenAPI to MCP tool mapping with automatic schema adaptation for path, query, and body parameters
  - API request enricher framework for customizing HTTP requests to downstream APIs
  - JSON double serialization mitigation for handling malformed LLM outputs
- Authentication and OAuth
  - Custom auth types, such as API key, are supported via configurable authentication API endpoint
  - OAuth authentication support with automatic authorization server discovery 
  - OAuth scope discovery from OpenAPI specifications with minimal scope calculation algorithms
- MCP transports and Spring Boot integration
  - Support for stdio, SSE and streamable HTTP MCP transport protocols
  - Spring Boot auto-configuration with externalized configuration properties
