# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Changed

- **Breaking:** `AuthChallenge.unauthenticated` no longer takes a `retryable` argument, and the `ssr` profile no longer answers an invalid access token with a meta-refresh page that reloads the URL with a `csroidcredirect` parameter. That page existed to get the `SameSite=Strict` refresh token sent on a second request. With a `Lax` refresh token the first request has it, so the request refreshes or redirects to the login path directly. A custom `AuthChallenge` must drop the parameter.
- The OIDC refresh token cookie is `SameSite=Lax`. It was `SameSite=Strict`, which made a browser withhold it when the user followed a link from another site.

## [0.14.0] - 2026-12-17

### Changed

- **Breaking:** Depends on `org.lattejava:jwt:0.3.0`. That release removes `JSONProcessor`, `LatteJSONProcessor` and the `JWTEncoder` and `JWTDecoder` constructors that take one, moves the JSON parse limits on `JWTDecoder.Builder` and `FetchLimits.Builder` to `jsonParserConfig(...)`, removes the public all-argument constructors of `Header`, `JSONWebKey` and `OpenIDConnectConfiguration`, and renames `JSONWebKey.other()` to `customParameters()`, `JSONWebKey.key_ops()` to `keyOps()` and `OpenIDConnectConfiguration.otherClaims()` to `customMetadata()`. Code that calls those from an application using this module needs the same changes. It also stops a second JWKS fetch when a key lookup races a finishing refresh.
- Depends on `org.lattejava:json:0.5.2` for the generated JSON runtime, which adds support for members typed `java.lang.Object`.

## [0.13.0] - 2026-12-16

### Added

- `BrowserSettings.Builder` has `accessTokenCookieName`, `idTokenCookieName` and `refreshTokenCookieName` for renaming the token cookies written by the default cookie transport, for example to `__Host-access_token`. The id token cookie is readable by scripts, so `build()` throws `IllegalStateException` when its name has the `__Http-` or `__Host-Http-` prefix. A `null` name is rejected by the builder method.
- `OIDCConfig.Builder.accessTokenValidator(Predicate<JWT>)` sets a check that every access token must pass, so an id token presented as an access token can be rejected. It is off by default because the way a token's type is marked differs by IdP. For FusionAuth use `jwt -> "at".equals(jwt.getString("tty"))`; for an IdP that follows RFC 9068 use `jwt -> "at+jwt".equals(jwt.header().typ())`. A token is rejected when the predicate returns `false` or throws. `OIDCConfig` has a new record component, `accessTokenValidator`.

### Changed

- **Breaking:** Depends on `org.lattejava:http:0.4.0`. That release adds `org.lattejava.http.BadRequestException`, so a file that imports both the `org.lattejava.http` and `org.lattejava.web` modules and uses `BadRequestException` no longer compiles until it adds `import org.lattejava.web.BadRequestException;`.
- **Breaking:** A `GET` route also serves `HEAD` requests for its path, unless the path has its own `HEAD` route. The handler sees `HEAD` from `getMethod()`, and the HTTP server drops the response body. The `Allow` header on a 405 lists `HEAD` wherever it lists `GET`. Before, the HTTP server rewrote `HEAD` to `GET` before routing, so a `HEAD` route never ran.
- **Breaking:** Request methods are matched case-sensitively. A lowercase `get` no longer reaches a `GET` route and gets a 405. Methods passed to `route(...)` are still uppercased.
- `Cookies` gives names with a cookie prefix the attributes browsers require. A `__Secure-` or `__Http-` cookie is always written with `Secure`. A `__Host-` or `__Host-Http-` cookie is always written with `Secure` and `Path=/` and without a `Domain`. Before, `Secure` followed the request scheme, so a prefixed cookie written on a plain-HTTP request was dropped by browsers. Asking for a conflicting attribute, including `httpOnly(false)` on `__Http-` or `__Host-Http-`, throws `IllegalStateException`. The `Cookies` Javadoc says when to use each prefix and which browsers enforce it.
- `OIDCTestFixture` fills the `WebTest` cookie jar with the cookies that `BrowserSettings.tokenWriter()` writes, and `logout()` removes the ones it clears. The jar now holds the application's configured cookie names and attributes. A fixture given a `TokenWriter` that writes no cookies no longer adds `access_token`, `id_token` and `refresh_token` cookies.

### Fixed

- A login through an identity provider on another site no longer fails with `invalid_state`. The state and return-to cookies were `SameSite=Strict`, and a browser does not send those on the callback when the navigation was started by the provider's login page. They are now `SameSite=Lax`. Providers on the same site as the application, including `localhost` on another port, were not affected.
- A token refresh that fails because the IdP is down no longer signs the user out. When the token endpoint can't be reached or answers with a 5xx, `authenticated()` now responds through the profile's unavailable handling (503 by default) and leaves the token cookies alone, the same as it does when token validation can't reach the IdP. Before, the token cookies were cleared and the browser was redirected to login. A refresh the IdP rejects still clears the cookies and challenges.
- A request whose path matches a route but whose method does not now runs the middleware installed at the root and on the matching prefixes before the `405` response is written, the same as a `404`. Before, a `405` skipped every middleware: a root middleware that answers `OPTIONS` never saw a preflight for a route without an `OPTIONS` handler, a wrong-method request under a prefix protected by `authenticated()` got `405` and `Allow` instead of the authentication challenge, and `SecurityHeaders` were missing from the response. Per-route middleware still does not run, because no route was selected.
- `ExceptionHandler.DEFAULT_RENDERER` writes valid JSON for any message and sets `Content-Type: application/json`. It escaped only `"`, so a message with a backslash, a newline or another control character produced a body that JSON parsers reject.
- `BodySupplier.of` returns `413` for a body over `maxRequestBodySize`. The body was read inside the `try` that turns parse failures into `400`, so an oversized body was reported as JSON that could not be parsed.
- `WebTest.buildURI` appends URL parameters to a query string already in the path. `get("/search?id=7")` with `withURLParameter("k", "v")` used to send `/search?id=7?k=v`, and now sends `/search?id=7&k=v`.
- `StaticResources` serves only files inside its subdirectory. A request path with dot segments that resolved to another directory under `baseDir` was served, and now returns 404.
- `install` on a prefix that has a path parameter, such as `web.prefix("/orgs/{org}", org -> org.install(auth))`, throws `IllegalArgumentException`. Middleware installed there was accepted and never ran. Install it on a literal prefix or pass it to each route.
- The OIDC login uses a PKCE code verifier that is separate from the `state` value and is kept only in the state cookie, as `state.verifier`. The verifier used to be the `state`, which is sent in the authorize and callback URLs.
- Token and introspection requests to the identity provider fail after 10 seconds. A provider that accepted the connection and never answered left the request's thread blocked with no limit, while the browser got a closed connection with no response after about 20 seconds. A timeout is handled like any other failed call to the provider.
- The OIDC return-to value is a path only. `/login?return_to=` and the callback both accept a value only when it starts with a single `/` and has no control characters or backslashes, and the redirect for an unauthenticated request stores the request's path and query string instead of its URL without the query string, so `/reports?id=7` returns to `/reports?id=7` after login. A value with a semicolon is also ignored, because a cookie value cannot hold one; it used to produce a 500. Before, `/login?return_to=` accepted a path containing a tab, which browsers read as a URL for another host, and the callback redirected to whatever the return-to cookie held. An application that writes the return-to cookie itself must store a path; a full URL, including one on its own origin, is now ignored and the browser goes to the post-login page.
- `Messages` caches only message files that exist, keyed by their resolved path. Lookups for missing files, and for the same file reached through different request paths, were each cached, so the cache grew with the paths requested.
- `start` can be retried after it fails, for example because the port is in use. Before, the retry returned without listening while logging that the application was available, and `start(int)` kept the failed listener, so a retry on another port tried the failed one again. A `start(int)` call on a running `Web` also no longer leaves an extra listener in its configuration.

## [0.12.1] - 2026-12-05

### Fixed

- `WebTest.withURLParameter` sends the parameter's value. `buildURI` was encoding the key on both sides of the `=`, so `withURLParameter("lang", "uz")` sent `?lang=lang`.

## [0.12.0] - 2026-09-10

### Changed

- **Breaking:** `Web` is now a `Configurable` class, which is the same interface that `HTTPServer` implements. This makes it fully configurable directly. However, this caused the `start(HTTPListener...)` method to be removed. 

## [0.11.0] - 2026-09-10

### Changed

- **Breaking:** `Messages` reads from `<baseDir>/messages` instead of `<baseDir>/web/messages`. `Web.baseDir(Path)` now names the same directory for messages and for files served by `files()`, which is the application's `web` directory.

## [0.10.0] - 2026-09-10

### Added

- `RequestContext` exposes the current `HTTPRequest` and `HTTPResponse` as `ScopedValue`s that `Web` binds for the duration of every request. A DI framework can read them from a prototype-scoped provider to inject the request and response into handlers, controllers, and services.

### Changed

- `Flash` messages have a freeform type. `addMessage(type, message)` replaces `addMessage(message)`, `messages()` returns the messages grouped by type, and `messages(type)` and `hasMessages(type)` read one type. The cookie JSON is now `{"messages":{"<type>":[...]}}`; cookies in the earlier bare-array shape read as no messages.

## [0.9.0] - 2026-09-10

### Added

- `Messages` constructors that take a base directory, request path, and optional locale instead of a request. Tests that drive a server through `WebTest` can fetch the expected text from the same files the server reads.

### Changed

- `Messages` reloads a properties file when it changes on disk. Every lookup compares the file's last-modified time and size to the cached copy, so edits, new files, and deleted files take effect on the next request without a restart.

## [0.8.0] - 2026-09-10

### Added

- `Messages` for locale-aware display text loaded from properties files under `web/messages`, laid out to mirror the URL path. Lookups fall back from page to section to site. `MissingMessageException` is thrown for undefined keys via `get`.
- `Flash` wrapper around the `flash` cookie for messages that survive a redirect, plus the `FlashMessages` middleware that keeps the cookie in step with the request.
- Dependency injection support. Register an `Injector` with `Web.injector(...)` and use `Web.inject(...)` to construct `Middleware`, `Handler`, controller handlers, and controller body handlers from any DI framework.

[Unreleased]: https://github.com/latte-java/web/compare/0.8.1...HEAD
[0.8.1]: https://github.com/latte-java/web/compare/0.8.0...0.8.1
[0.8.0]: https://github.com/latte-java/web/compare/0.7.0...0.8.0
