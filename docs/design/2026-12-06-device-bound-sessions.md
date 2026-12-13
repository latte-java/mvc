# Device bound sessions (DBSC)

## Motivation

A session cookie is a bearer credential. Malware that copies the cookies out of a browser profile can replay them from another machine for as long as they live, and the 30-day `refresh_token` cookie written by the OIDC module lives a long time.

Device Bound Session Credentials (DBSC) closes that hole. The browser creates a key pair whose private key stays in the device's TPM or Secure Enclave, registers the public key with the server, and from then on has to sign a server challenge with that key every time a short-lived cookie needs renewing. Stolen cookies stop working when the short-lived cookie expires, because the thief cannot produce the signature.

This design adds an opt-in `org.lattejava.web.dbsc` package that implements the server side of DBSC for any cookie an application chooses to protect. Session state sits behind a `DBSCStore` interface. The default store keeps no server state. The OIDC module is one consumer of the package, switched on with a single builder call; an application can bind its own cookies the same way.

DBSC shipped in Chrome 146 on Windows. The protocol is a W3C WebAppSec Editor's Draft that describes itself as early, and header names changed during the origin trials. Everything here is therefore off unless enabled, and a browser without DBSC keeps working exactly as it does today.

## Protocol summary

Only what the server has to do. Field names are from the Editor's Draft dated 2026-12-09.

| Step | Direction | What happens |
|------|-----------|--------------|
| Offer | Server to browser | Any response may carry `Secure-Session-Registration: (ES256 RS256); path="/dbsc/register"; challenge="..."` |
| Register | Browser to server | `POST` to `path` with `Secure-Session-Response: "<proof JWT>"`. The proof header carries the new public key as `jwk`, and the payload `jti` is the challenge |
| Instructions | Server to browser | `200` with a JSON body naming the session, the refresh URL, the scope, and the cookies that are bound |
| Refresh | Browser to server | When a bound cookie is missing or expired the browser holds the page's request and sends `POST` to the refresh URL with `Sec-Secure-Session-Id: "<id>"` |
| Challenge | Server to browser | `403` with `Secure-Session-Challenge: "<challenge>";id="<id>"` |
| Proof | Browser to server | Same `POST` again, now with `Secure-Session-Response` signed by the device key over that challenge |
| Renew | Server to browser | `200` with a fresh `Set-Cookie` for the bound cookie. The held request is then sent |

How the browser reacts to a refresh or registration response:

| Status | Browser behavior |
|--------|------------------|
| `403` | Sends the request again with a proof over its cached challenge. The draft sets no retry cap |
| `407`, `429`, `3xx`, `5xx`, network error | Gives up for now and sends the held request without the cookie. The session survives |
| Any other `4xx` | Terminates the session |
| `200` with `{"continue": false}` | Terminates the session |

A browser only refreshes for a request whose initiator is same-origin with the session (same-site when `include_site` is true). A navigation that starts on another site is sent without a refresh, so it can arrive with no bound cookie while the session is perfectly healthy.

## What "sealing" means

The server must remember which public key belongs to which session, otherwise it cannot check a proof. The usual answer is a database row. Sealing is the stateless alternative: the server encrypts the session record with AES-256-GCM under a key only it holds and hands the ciphertext to the browser in a cookie. The browser returns it on every refresh, the server decrypts it, and the record is back without a lookup. GCM authenticates as well as encrypts, so the browser can neither read the record nor change it.

`web` already does this for encrypted cookies through `CookieCrypto`, which this design reuses.

The record that gets sealed holds the session identifier, the public key, and the long-lived credential (for OIDC, the refresh token). Keeping the credential and the key in the same sealed value is what makes the binding hold. A thief who copies the cookie has the refresh token only in a form the server will open, and the server sees in the same record that the session is bound and demands a proof. There is no separate "this session is bound" flag for the thief to strip.

Sealing does not stop the cookie being stolen, and it does not need to. Malware can copy the sealed cookie as easily as any other. What it cannot copy is the private key in the TPM, and the sealed cookie is only honored at the refresh endpoint alongside a signature from that key. Sealing is where the server keeps its notes. The proof is the protection.

### Sealing format

A sealed value is written as `1.` followed by the `CookieCrypto` output, which is unpadded Base64URL of the nonce, ciphertext, and tag. The leading number names the format, so a later release can add a second cipher and still open values sealed by this one.

AES-256-GCM is the only cipher in version 1 and there is no setting to change it. It is a symmetric cipher, and symmetric ciphers with 256-bit keys are already considered safe against quantum attack; the post-quantum migration concerns public-key algorithms. The public-key part of DBSC is the device key, whose algorithm is chosen by the browser from what the draft allows. ChaCha20-Poly1305 is the natural second cipher if one is ever wanted, and it would be added in `CookieCrypto` under a new format number.

## Which cookies can be bound

Any cookie, with one condition: the server must be able to reissue it. DBSC protects a short-lived cookie by making its renewal depend on the device key, so a bound cookie has to be something the refresh endpoint can mint again from a longer-lived credential. A cookie that is itself the long-lived secret is bound by splitting it in two, the secret moving into the sealed session record and a short-lived stand-in taking its place. `BoundValue` below does that split for a plain value.

Binding has a running cost. Each renewal is two round trips and a TPM signature, and the browser holds the page's requests while it happens. With a ten-minute cookie that is one pause every ten minutes of activity. That is worth paying for a cookie that authenticates the user. It buys nothing for preferences, flash messages, CSRF tokens, or anything else a thief gains nothing by replaying.

One session can bind several cookies, and they are all reissued together. Cookies that need different lifetimes or different credentials go in separate `DBSC` instances, each with its own `sessionCookieName` and endpoint paths. A browser can hold several sessions for one site.

## Package layout

`org.lattejava.web.dbsc` is exported from the existing `org.lattejava.web` module, alongside `oidc` and `jte`. It needs nothing beyond the `jwt` and `json` dependencies `web` already has. `org.lattejava.web.dbsc.internal` is not exported.

The package knows nothing about OIDC. The OIDC module depends on it, never the reverse.

The package is marked experimental. Its `package-info` says the public API may change in a minor release of `web` until the draft stabilizes, so tracking the draft does not force a major release. The OIDC builder method `deviceBound` carries the same note.

A separate artifact was considered and rejected. The package uses `CookieCrypto` from `web`'s unexported `internal` package, and `web`'s OIDC code calls the package, which itself needs `web`. Java modules do not allow that cycle, so a separate artifact would mean moving OIDC out of `web` as well or having it find DBSC through `ServiceLoader`. A header rename in the draft forces users to upgrade whichever artifact holds the code, so splitting buys no isolation either.

## Public API

### `DBSCSettings`

```java
public record DBSCSettings(
    Set<Algorithm> algorithms,
    List<BoundCookie> boundCookies,
    Duration challengeLifetime,
    Duration cookieSkew,
    boolean includeSite,
    Duration registrationChallengeLifetime,
    String registrationPath,
    String refreshPath,
    boolean reissueOnRegistration,
    String sessionCookieName,
    Duration sessionLifetime,
    DBSCStore store
) {
  public static Builder builder(byte[]... encryptionKeys);
  public static Builder builder(SecretKey... encryptionKeys);
}
```

| Setting | Default | Purpose |
|---------|---------|---------|
| `encryptionKeys` | Required | AES-256 keys. The first seals, all open, so keys can be rotated. Used for challenges, and for the default store. A retired key must stay in the list for at least `sessionLifetime`, or every handle sealed under it stops opening and its user is sent to login |
| `algorithms` | `ES256`, `RS256` | Offered in the registration header. `none` is never offered |
| `boundCookies` | Required standalone; defaulted by the OIDC integration | The short-lived cookies the browser must keep fresh |
| `challengeLifetime` | 60 seconds | Maximum age of a refresh challenge |
| `cookieSkew` | 30 seconds | For integrations to subtract from a bound cookie's `Max-Age` so the cookie expires before the token inside it |
| `includeSite` | `false` | `scope.include_site`. Origin-scoped by default |
| `registrationChallengeLifetime` | 5 minutes | Maximum age of a registration challenge |
| `registrationPath` | `/dbsc/register` | |
| `refreshPath` | `/dbsc/refresh` | |
| `reissueOnRegistration` | `true` | Call the issuer when the key is registered, so it can rotate the credential. Whether it rotates is up to the issuer. See Registration |
| `sessionCookieName` | `dbsc_session` | Base name of the cookie that carries the store handle. See Cookies |
| `sessionLifetime` | 30 days | Sliding lifetime of a session, renewed on every successful refresh |
| `store` | `SealedDBSCStore` built from `encryptionKeys` | |

`algorithms` is limited by the draft, which says the proof's `alg` must be `RS256` or `ES256`. The browser generates the key, so offering `ES384` or `PS384` would only produce a registration no browser answers. The setting is a set so that new values can be offered when the draft adds them; the `jwt` library already verifies them.

Both paths can be changed. Nothing about them is fixed in the browser: the registration path is advertised in the `path` parameter of `Secure-Session-Registration`, and the refresh path in `refresh_url` in the session instructions. They must be on the same site as the page and served over HTTPS.

`sessionCookieName` names the single handle cookie of one `DBSC` instance. The cookies that instance protects are listed in `boundCookies`, and there can be any number of them.

`BoundCookie` is `record BoundCookie(String name, String domain, String path, boolean httpOnly, Cookie.SameSite sameSite)`. The browser matches a cookie to the session on name, `Domain`, `Path`, `Secure`, `HttpOnly`, and `SameSite`, so these must equal what is actually written. `Secure` is taken from the request the same way `Cookies` detects it.

Every bound cookie's `domain` and `path` must cover `refreshPath`, and `build()` throws `IllegalArgumentException` when one does not. The browser caches a `Secure-Session-Challenge` only from a response that could set one of the session's cookies (§8.7). A `403` challenge from a refresh URL outside every cookie's path is never cached, the browser retries with its old challenge, and the draft sets no retry cap. One matching cookie is enough for the browser; requiring all of them keeps the rule simple.

### `DBSCSession`

```java
@JSON
public record DBSCSession(
    String algorithm,        // null until bound
    Instant boundAt,         // null until bound
    Instant createdAt,
    String credential,
    Instant expiresAt,
    String id,
    Map<String, Object> jwk  // null until bound
) {
  public boolean bound();
}
```

`id` is 128 random bits, Base64URL encoded. It is the DBSC `session_identifier`. `credential` is an opaque string owned by the integration. `expiresAt` is set by `DBSC` from `sessionLifetime`, so every store sees the same lifetime.

### `DBSCStore`

```java
public interface DBSCStore {
  String create(DBSCSession session);
  DBSCSession find(String handle);
  void remove(String handle);
  String update(String handle, DBSCSession session);

  default boolean consumeChallenge(String sessionId, String challengeId, Instant expiresAt) {
    return true;
  }
}
```

A handle is the string placed in the handle cookie. The store decides what it is.

| Method | Contract |
|--------|----------|
| `create` | Persists a new session and returns its handle |
| `find` | Returns the session, or `null` when the handle is unknown, tampered with, or past `expiresAt`. Never throws for a bad handle |
| `remove` | Forgets the session. A no-op for an unknown handle |
| `update` | Persists a changed session and returns the handle to send from now on, which may be the same one |
| `consumeChallenge` | Returns `true` the first time it sees `challengeId` for `sessionId` and `false` on every later call. The record can be discarded after `expiresAt`. The default returns `true` always, which leaves challenges reusable within their lifetime |

A persistent implementation should override `consumeChallenge`. It already has the storage, and doing so makes every challenge single-use, which closes the replay window described under Challenges. The check must be atomic, an insert that fails on a duplicate key for example, or two concurrent replays can both pass.

`SealedDBSCStore` is the default. Its handle is the sealed record itself: `create` and `update` encrypt the JSON of the session, `find` decrypts it and returns `null` on any integrity failure or when `expiresAt` has passed, and `remove` does nothing. The AAD is the fixed string `dbsc-session`, not the cookie name, because the cookie name gains or loses its `__Host-` prefix with the request's scheme.

A persistent implementation returns a random identifier as the handle and keeps the record in its own storage. That buys server-side revocation, which the sealed store cannot offer. Revoking by user or by session `id` is that implementation's own API; nothing in this package needs it. `find` runs once per authenticated request under the OIDC integration, so a persistent store should expect that read rate.

### `DBSCCredentialIssuer`

The integration's side of a refresh.

```java
public interface DBSCCredentialIssuer {
  String issue(HTTPRequest req, HTTPResponse res, String credential) throws Exception;
}
```

Called after a proof has been verified. It writes the bound cookies to the response and returns the credential to keep, which is the same string or a rotated one. Returning `null` means the credential is no longer good and the session ends. Throwing `ServiceUnavailableException` means try again later.

### `DBSC`

```java
public final class DBSC {
  public DBSC(DBSCSettings settings);

  public void begin(HTTPRequest req, HTTPResponse res, String credential);
  public DBSCSession current(HTTPRequest req);
  public void end(HTTPRequest req, HTTPResponse res);
  public Middleware endpoints(DBSCCredentialIssuer issuer);
  public void expireBoundCookies(HTTPRequest req, HTTPResponse res);
  public DBSCSettings settings();
}
```

| Method | Behavior |
|--------|----------|
| `begin` | Always starts a new unbound session with a new `id` holding `credential`. Removes the session named by the request's handle cookie first, if there is one. Writes the new handle cookie. It does not offer registration; see Registration |
| `current` | The session named by the request's handle cookie, or `null` |
| `end` | Removes the session from the store and clears the handle cookie |
| `endpoints` | Middleware that answers `registrationPath` and `refreshPath`, adds `Secure-Session-Registration` to same-origin navigations and `fetch` requests of an unbound session, and passes everything else down the chain |
| `expireBoundCookies` | Clears each bound cookie, which makes a DBSC browser refresh before its next same-origin request |

`begin` never reuses an existing session. If it did, an attacker able to plant a handle cookie in the victim's browser (from a sibling subdomain, for example) would have the victim's credential written into a record the attacker controls. Only the refresh endpoint carries a session forward.

Standalone use, for an application with its own login:

```java
DBSC dbsc = new DBSC(DBSCSettings.builder(key)
    .boundCookie(new BoundCookie("sid", null, "/", true, Cookie.SameSite.Lax))
    .build());

web.install(dbsc.endpoints((req, res, credential) -> {
  String shortLived = sessions.mint(credential);   // null if the login was revoked
  if (shortLived == null) {
    return null;
  }
  cookies.write("sid", shortLived).maxAge(Duration.ofMinutes(10)).sameSite(Cookie.SameSite.Lax).to(req, res);
  return credential;
}));

web.post("/login", (req, res) -> {
  String longLived = sessions.login(req);
  dbsc.begin(req, res, longLived);
  // ... write the first short-lived cookie and redirect
});
```

### `BoundValue`

Binds one cookie that holds a plain value, with no issuer to write. It is the short route for an application that has a long-lived cookie today and wants it protected.

```java
public final class BoundValue {
  public BoundValue(DBSC dbsc, String cookieName, Duration lifetime);

  public void clear(HTTPRequest req, HTTPResponse res);
  public DBSCCredentialIssuer issuer();
  public String read(HTTPRequest req, HTTPResponse res);
  public void write(HTTPRequest req, HTTPResponse res, String value);
}
```

| Method | Behavior |
|--------|----------|
| `write` | Calls `DBSC.begin` with `value` as the credential and writes the first short-lived cookie |
| `read` | The value, or `null`. See the table below |
| `clear` | Clears the cookie and calls `DBSC.end` |
| `issuer` | Pass to `DBSC.endpoints`. Reissues the short-lived cookie from the credential and never rotates it. Under `reissueOnRegistration` that costs one cookie write and no network call |

The cookie named `cookieName` holds the value and an expiry time, sealed with the cookie name as AAD, and lives for `lifetime`. The application never accepts the raw value from the browser, only what `read` returns, so a copied cookie is good for at most `lifetime`.

| Session | Short-lived cookie | `read` returns |
|---------|--------------------|----------------|
| None | Any | `null` |
| Unbound | Valid | The value |
| Unbound | Absent or expired | The value, after writing a new cookie. This is a browser without DBSC and it behaves like a long-lived cookie |
| Bound | Valid | The value |
| Bound | Absent or expired | `null` |

`cookieName` must be one of the settings' `boundCookies`, which supplies its attributes.

```java
DBSC dbsc = new DBSC(DBSCSettings.builder(key)
    .boundCookie(new BoundCookie("remember_me", null, "/", true, Cookie.SameSite.Lax))
    .build());
BoundValue rememberMe = new BoundValue(dbsc, "remember_me", Duration.ofMinutes(10));

web.install(dbsc.endpoints(rememberMe.issuer()));
web.post("/login", (req, res) -> rememberMe.write(req, res, tokens.create(user)));
web.get("/account", (req, res) -> {
  String token = rememberMe.read(req, res);
  // ...
});
```

A bound session can reach the application without its cookie while still healthy, because the browser does not refresh for a navigation that began on another site. An application that gets `null` from `read` while `dbsc.current(req)` is bound should answer with a same-origin reload once before treating the user as signed out, as the OIDC integration does.

Because `BoundValue` cannot replace the value the application gave it, it cannot close the pre-registration window. A handle copied between `write` and registration stays good until the session expires. An application that needs that window closed writes its own issuer and rotates its credential when called at registration.

## Cookies

| Cookie | Lifetime | Contents | Bound by DBSC |
|--------|----------|----------|---------------|
| Handle | `sessionLifetime`, rewritten on each refresh | Store handle. `HttpOnly`, `SameSite=Lax`, `Path=/`, no `Domain` | No. It is the long-lived half |
| Each `BoundCookie` | Short, set by the issuer | Whatever the integration authenticates with | Yes |

The handle cookie is named `__Host-` plus `sessionCookieName` on a secure request, which stops other subdomains from setting it. On plain HTTP, which only happens in local development, the prefix is dropped because browsers reject `__Host-` cookies without `Secure`.

The handle is `Lax` because the first page after an OIDC login is reached through a redirect chain that began at the identity provider, and a `Strict` cookie is withheld from that navigation. `endpoints` needs the handle there to see that the session is unbound and offer registration. `Lax` cookies are still not sent on cross-site `POST`, which is what protects the two endpoints from other sites.

With the sealed store the handle holds the public key and the credential. A P-256 key and an opaque refresh token come to roughly 500 bytes. An RSA-2048 key with a JWT refresh token can pass 2 KB. `SealedDBSCStore` throws `IllegalStateException` from `create` and `update` when the handle would exceed 4,096 bytes, since browsers drop larger cookies silently.

## Challenges

A challenge is a sealed value, so the server stores none.

| Kind | Sealed contents | AAD | Accepted when |
|------|-----------------|-----|---------------|
| Registration | Session `id`, a random challenge id, issue time | `dbsc-registration` | The `id` equals the current session's and the age is within `registrationChallengeLifetime` |
| Refresh | Session `id`, a random challenge id, issue time | `dbsc-refresh` | The `id` equals the current session's and the age is within `challengeLifetime` |

Different AAD strings stop one kind being accepted as the other.

Whether a challenge can be answered more than once depends on the store. After a proof verifies, both endpoints call `DBSCStore.consumeChallenge` with the challenge id and the time the challenge stops being valid, and treat `false` as a stale challenge.

| Store | Challenges | Consequence |
|-------|------------|-------------|
| `SealedDBSCStore` | Reusable within their lifetime | A proof captured together with the handle cookie can be replayed for up to `challengeLifetime`, yielding one more short-lived cookie. Capturing a proof needs access to the device at that moment, and the draft asks only for a short lifetime |
| Persistent, with `consumeChallenge` overridden | Single-use | A captured proof is worthless once the browser has used it |

The sealed store cannot do better because single use needs something remembered on the server.

## Registration

```mermaid
sequenceDiagram
  participant B as Browser
  participant S as Server
  S->>B: login response: Set-Cookie handle (unbound), Set-Cookie bound cookie
  B->>S: same-origin navigation or fetch, Cookie handle
  S->>B: page, Secure-Session-Registration
  B->>S: POST /dbsc/register, Secure-Session-Response (proof with jwk), Cookie handle
  S->>S: verify proof, reissue credential, bind key
  S->>B: 200 session instructions, Set-Cookie handle (bound), Set-Cookie bound cookie
```

### Offering registration

`endpoints` adds `Secure-Session-Registration`, with a new registration challenge, to a request that has an unbound session, carries `Sec-Fetch-Site: same-origin`, and has `Sec-Fetch-Dest` of `document` (a navigation) or `empty` (`fetch` and XHR). It sets the header before passing the request down the chain. Images, scripts, stylesheets, and other subresources are never offered registration, which keeps one page load from starting a registration per asset.

`fetch` and XHR are included because an SPA loads one document and then talks to the server only through `fetch`. With navigations alone it would never be offered registration.

The offer is not made on the login response. The browser's registration request inherits the origin and initiator of the response that offered it (§8.8). After an OIDC login that response belongs to a redirect chain that began at the identity provider, so the registration `POST` can count as cross-site, the `Lax` handle is withheld, and the session never binds without any visible error. An offer on a same-origin request makes the registration request same-origin.

The page an OIDC login lands on is reached through that same redirect chain, so it is not a same-origin navigation either. Under the OIDC integration, `CallbackHandler` therefore sends the post-login redirect through the existing meta-refresh page when `deviceBound` is set. The landing page is then a navigation started by our own page, and it is offered registration. Without that, an SSR application would stay unbound until the user's second page view.

The offer repeats on every eligible request until the session is bound. In a browser without DBSC that is every navigation and `fetch` for the life of the session, at the cost of one AES-GCM seal and a header of about 250 bytes. Two offers close together can start two registrations; see Limitations.

### Handling the registration request

`registrationPath` handles the `POST`:

| Check | Failure response |
|-------|------------------|
| Method is `POST` | `405` |
| `Secure-Session-Response` present and a valid sf-string | `400` |
| Handle cookie resolves to a session | `401` |
| Session is unbound | `409` |
| Proof `typ` is `dbsc+jwt`, `alg` is one of `algorithms`, a `jwk` is present | `400` |
| Key is P-256 for `ES256`, or RSA of at least 2,048 bits for `RS256` | `400` |
| Signature verifies under that `jwk` | `400` |
| `jti` opens as a registration challenge for this session and is fresh | `400` |
| `consumeChallenge` returns `true` | `400` |
| With `reissueOnRegistration`, issuer returns a credential | `400`, after `end` |
| With `reissueOnRegistration`, issuer does not throw `ServiceUnavailableException` | `503`, session untouched |

On success the handler calls the issuer when `reissueOnRegistration` is set, which reissues the bound cookies and may return a rotated credential. Only then does it store the `jwk`, `alg`, `boundAt`, and the returned credential in the session, write the new handle cookie, and return the session instructions. A failed issuer call therefore leaves the session unbound. A `503` makes the browser abandon this registration (§8.8 treats `5xx` as "give up for now"), and the next eligible request offers it again.

The `409` stops a thief who has copied a bound handle from registering a key of their own. It does nothing for a handle copied while still unbound when the store is sealed, since the server cannot know the original has since been bound. That is the pre-registration window, and `reissueOnRegistration` is the mitigation when the issuer rotates the credential: the copy then holds a dead credential. For OIDC that needs one-time-use refresh tokens at the identity provider. A persistent store closes the window fully, because binding changes the one stored record.

### Session instructions

The `@JSON` record `internal.SessionInstructions`, written as:

```json
{
  "session_identifier": "kq3V0m1c8mVxkq3V0m1c8g",
  "refresh_url": "/dbsc/refresh",
  "scope": {
    "include_site": false,
    "scope_specification": [
      {"type": "exclude", "domain": "*", "path": "/dbsc/register"}
    ]
  },
  "credentials": [
    {"type": "cookie", "name": "access_token", "attributes": "Path=/; Secure; HttpOnly; SameSite=Lax"}
  ]
}
```

The refresh URL is excluded from scope by the browser already.

## Refresh

```mermaid
sequenceDiagram
  participant B as Browser
  participant S as Server
  B->>S: POST /dbsc/refresh, Sec-Secure-Session-Id, Cookie handle
  S->>B: 403, Secure-Session-Challenge
  B->>S: POST /dbsc/refresh, Sec-Secure-Session-Id, Secure-Session-Response (proof)
  S->>S: verify proof with stored key, call issuer
  S->>B: 200, Set-Cookie bound cookie, Set-Cookie handle
```

| Check | Failure response |
|-------|------------------|
| Method is `POST` | `405` |
| `Sec-Secure-Session-Id` present and a valid sf-string | `400` |
| Handle cookie resolves to a bound session whose `id` equals the header | `401` |
| `Secure-Session-Response` present | `403` with a new challenge |
| Proof `typ` is `dbsc+jwt` and `alg` equals the session's | `401` |
| Signature verifies under the session's stored `jwk` | `401` |
| `jti` opens as a fresh refresh challenge for this session | `403` with a new challenge |
| `consumeChallenge` returns `true` | `403` with a new challenge |
| Issuer returns a credential | `401`, after `end` |
| Issuer does not throw `ServiceUnavailableException` | `503`, session untouched |

A `jti` that cannot be opened is treated the same as a stale one. The browser may be holding a challenge sealed under a key that has since been retired, and a `401` there would end a healthy session.

A `jwk` in a refresh proof is ignored. §9.10 says a refresh proof must not carry one, and accepting it anyway is deliberate: the stored key is the only one consulted, so the extra member changes nothing.

On success the handler sets `expiresAt` to now plus `sessionLifetime`, stores the returned credential, calls `update`, rewrites the handle cookie, and returns `200` with an empty body, which the browser reads as "no change to the session".

Every `401` here makes the browser terminate its DBSC session. A failed proof does not remove the session from the store, because that would let anyone holding a copied handle log the real user out. The only things that remove a session are `end` (logout), `begin` (a new login), and the issuer returning `null`.

Both endpoints send `Cross-Origin-Resource-Policy: same-origin`, `X-Frame-Options: DENY`, and `Cache-Control: no-store`, and never send any `Access-Control-*` header. `Sec-Secure-Session-Id` is a forbidden header name for page script, so its presence shows the request came from the browser itself.

A bare `403` from another middleware looks to the browser like a challenge response and triggers a retry with no cap. `OriginChecks` therefore passes through any request that carries `Sec-Secure-Session-Id`, which only refresh requests do. Page script cannot set that header and the browser sends it only to the refresh URL the server gave it, so the exemption opens no way around the origin check, and the order in which the two middlewares are installed does not matter. Registration requests need no exemption, because the browser ignores a `403` to a registration.

## Proof verification

`internal.ProofVerifier` does not hand the proof to `JWTDecoder.decode`, because that parses the payload into a `JWT`, and the draft's own example sends `iat` as a string, which `JWT` rejects. DBSC needs no claim but `jti`, so the verifier depends on nothing else in the payload:

1. Reject a proof longer than 8 KB.
2. Read the header with `JWTDecoder.decodeHeaderUnsecured`. Require `typ` to be `dbsc+jwt`, `alg` to be one of `algorithms` (at refresh, the session's own `alg`), and no `crit` member.
3. Build the key. At registration it comes from the `jwk`, through `JSONWebKey.fromMap(...).toPublicKey()`; at refresh it is the session's stored `jwk`. `Verifiers.fromJWK` is not usable because it requires `kid` and `alg` members that a DBSC key does not carry.
4. Build the verifier with `Verifiers.forAsymmetric(alg, key)` and call `verify` over the first two segments of the compact form and the decoded third segment.
5. Only after the signature verifies, read `jti` with `JWTDecoder.decodeClaimsUnsecured`.

The proof carries no `exp`, and no time claim in it is checked. Freshness comes from the sealed challenge in `jti`.

The draft's normative text puts the registration `jwk` in the JWT header, while its worked example puts it in the payload. The verifier takes the header `jwk`, and when there is none it reads `jwk` from the unverified payload with `decodeClaimsUnsecured` before verifying. Either way the proof is self-signed, so reading the key before checking the signature gives nothing away.

## Structured fields

DBSC headers use RFC 9651 structured fields. `internal.StructuredFields` implements the four shapes needed and no more:

- Serialize an inner list of tokens with string parameters, for `Secure-Session-Registration`.
- Serialize a string item with string parameters, for `Secure-Session-Challenge`.
- Parse a string item while ignoring its parameters, for `Secure-Session-Response` and `Sec-Secure-Session-Id`.
- Parse a list of tokens with string parameters, for `Secure-Session-Skipped`.

§9.2 is inconsistent about whether `Secure-Session-Challenge` is a string or a list. One string item with an `id` parameter is valid under both readings, so that is what is sent.

A general codec belongs in `http` once a second user appears.

## OIDC integration

One builder call:

```java
BrowserSettings browser = BrowserSettings.builder()
    .deviceBound(DBSCSettings.builder(key).build())
    .build();

web.install(OIDC.sessionEndpoints(config, browser));
OIDC<JWT> oidc = OIDC.ssr(config, browser, Function.identity());
```

`deviceBound` applies to the `ssr` and `spa` profiles. The `api` profile has no cookies to bind, and `OIDC.custom` takes its reader, writer, and challenge as given, so neither is device bound. When `boundCookies` is empty the integration binds `access_token` with `Path=/`, `HttpOnly`, `SameSite=Lax`, matching `CookieTokenWriter`. A custom `TokenWriter` that names or scopes the access cookie differently must set `boundCookies` to match.

What changes when it is on:

| Piece | Change |
|-------|--------|
| `BrowserSettings` | Gains a nullable `DBSC deviceBound` component. `build()` creates the one `DBSC` instance and wraps the configured reader and writer in `DeviceBoundTokenReader` and `DeviceBoundTokenWriter`. The wrapper exposes the original writer to the rest of the OIDC internals |
| `DeviceBoundTokenWriter.write` | Passes the access and id tokens to the original writer with the refresh token removed. When the refresh token is not `null`, calls `DBSC.begin` with it. When it is `null` the session is left alone |
| `DeviceBoundTokenWriter.clear` | Clears through the original writer, then `DBSC.end` |
| `DeviceBoundTokenReader.read` | Access and id tokens from the original reader. Refresh token from the session's credential when the session is unbound, `null` when it is bound |
| `CallbackHandler` | Calls `tokenWriter().clear` before `write` on a successful login, so a login that returns no refresh token cannot leave an earlier session in place. Sends the post-login redirect through the meta-refresh page, so the landing page is a same-origin navigation and is offered registration |
| `SessionEndpoints` | Also dispatches `registrationPath` and `refreshPath` through `DBSC.endpoints`, with an `OIDCCredentialIssuer` built from the `OIDCConfig` |
| `OIDC.ssr`, `OIDC.spa` | Wrap the profile's challenge in `DeviceBoundChallenge` |
| `spa` profile behavior | Today `StatusChallenge` ignores `retryable` and answers `401`. With a bound session, `DeviceBoundChallenge` answers `307` to the same URL first, which makes `fetch` repeat the request, body included |

The plain `refresh_token` cookie is no longer written. The refresh token lives only inside the session record. Adding a component to the `BrowserSettings` record changes its canonical constructor, which is a source break for anyone not using the builder.

Because `write` always goes through `begin`, a refresh of an unbound session produces a new unbound session, which is offered registration again on its next eligible request.

The issuer is `internal.OIDCCredentialIssuer`. It runs the refresh grant with the credential and validates the new access token the way `Authentication` does after a refresh. It then writes the access and id tokens through the original writer, with the refresh token removed and `expiresIn` reduced by `cookieSkew`, and returns the new refresh token, or the old one if the provider did not rotate it. A `4xx` from the token endpoint returns `null`. A `5xx` or an I/O failure throws `ServiceUnavailableException`. `Tools.refresh` returns `null` for all of these today and needs a variant that tells them apart.

`cookieSkew` is applied only here, so only bound sessions get the shortened cookie. Unbound sessions keep today's cookie lifetimes.

The first time the issuer gets back the same refresh token it sent, it logs one `WARN` saying the provider does not rotate refresh tokens and that the pre-registration window and copied unbound handles stay open for the token's life. It logs once per `DBSC` instance.

### Recommended identity provider settings

Device binding works with any refresh token policy, but how long a copied unbound handle stays useful depends on it. Bound sessions are protected by the device key under every policy.

| Refresh token policy | Copied unbound handle works for | `reissueOnRegistration` | Overlapping refreshes | Refresh response lost on the way |
|----------------------|---------------------------------|-------------------------|-----------------------|----------------------------------|
| Reusable (FusionAuth's default) | The refresh token's whole life | Does nothing | Harmless | Harmless |
| One-time use, no grace period | Until the real browser's next refresh | Kills the copy | The second refresh fails and the session ends | Session ends |
| One-time use with a grace period | Until the next refresh plus the grace period | Kills the copy | Harmless within the grace period | Harmless when the retry comes within the grace period |

The documentation recommends one-time use with a grace period of about 60 seconds. In FusionAuth that is `refreshTokenUsagePolicy` set to `OneTimeUse` and `refreshTokenOneTimeUseConfiguration.gracePeriodInSeconds`.

### How `Authentication` behaves

`Authentication` is unchanged. The wrappers steer it.

With no session or an unbound one, behavior is today's, with the refresh token read from the session record instead of a cookie.

With a bound session and a valid access token, the request proceeds.

With a bound session and anything else, `Authentication` reaches `challenge.unauthenticated`: with `retryable` true when the access token was present but rejected (the reader withheld the refresh token), and false when it was absent. `DeviceBoundChallenge` handles both the same way and never ends the session:

| Condition, checked in order | Response |
|-----------------------------|----------|
| Request carries `Secure-Session-Skipped` whose `session_identifier` is this session's, with reason `unreachable` or `server_error` | The wrapped challenge's `unavailable` |
| Request carries `Secure-Session-Skipped` for this session with reason `quota_exceeded`, or a reason this release does not know | Skip to the last row: the user goes to login |
| Request does not carry the one-shot `csroidcredirect` marker | Expire the bound cookies and reload the same URL with the marker added. `ssr` uses the existing meta-refresh page, `spa` answers `307` |
| Marker present | The wrapped challenge's `unauthenticated` with `retryable` false, given the original writer. Token cookies are cleared, the session and its handle are kept, and the user is sent to login or receives `401` |

`unreachable` and `server_error` mean our refresh endpoint failed, which is temporary, so the user sees the unavailable page. `quota_exceeded` means the browser is rate-limiting refreshes, and the draft does not say for how long. Sending the user to login is usually a silent redirect through the identity provider and back, which is better than an error page that lasts as long as the quota.

The reload is a same-origin request with no bound cookie, which is exactly what makes a DBSC browser refresh. That covers a token the server rejected while its cookie was still alive, and it covers a navigation from another site that the browser sent without refreshing. The marker limits it to one attempt per request.

A bound session is never refreshed outside the refresh endpoint, and an ordinary request never ends one. The first property is what makes stolen cookies worthless. The second stops a thief with a copied handle from logging the real user out by presenting it without an access cookie.

A login that follows replaces the session through `begin`.

### Logout

With no `logoutEndpoint` configured, `LogoutHandler` calls `tokenWriter().clear`. With one, `LogoutReturnHandler` does when the provider redirects back. Either way the DBSC session ends on the server through `DBSC.end`. The browser still holds its side of the session, so its next in-scope request triggers one refresh, receives `401` because the handle cookie is gone, and the browser terminates the session.

## Security properties

| Threat | Outcome |
|--------|---------|
| Cookies copied from a bound session | The access cookie works until it expires. The handle cannot be refreshed without the device key, cannot be re-registered, and cannot be used to end the session |
| Cookies copied before registration completes | Replayable until the issuer rotates the credential at registration, or for the life of the credential if it does not rotate (OIDC with reusable refresh tokens, and `BoundValue`). Same exposure as today. Closed by a persistent store || Handle edited to drop the binding | Rejected. GCM authentication fails and `find` returns `null` |
| Attacker plants their own handle before the victim logs in | `begin` discards it and starts a new session. The `__Host-` prefix blocks planting from a subdomain |
| Cross-site page posts to the endpoints | The handle cookie is `SameSite=Lax` and is not sent on a cross-site `POST` |
| Refresh challenge used at registration, or the reverse | Rejected by AAD |
| Browser without DBSC | Session stays unbound and behaves as today |

## Limitations

- The sealed store cannot revoke a session on the server. Logout clears the cookie in the browser that asked, and a copied unbound handle stays good until the refresh token dies.
- Registration is offered on every same-origin navigation and `fetch` until the session is bound, so an SPA firing several requests at once can start several registrations. With the sealed store both succeed, and whichever response sets the handle last wins. If the browser keeps the other key, its next refresh fails the signature check, the browser ends its DBSC session, and the user goes through the one-shot reload and then login. A persistent store refuses the second with `409`.
- Retiring an encryption key before `sessionLifetime` has passed sends every user whose handle was sealed under it to login.
- Two refreshes of one session can overlap and both spend the same refresh token. This comes from one-time-use refresh tokens at the identity provider and has nothing to do with DBSC; `Authentication` has the same race today when parallel requests arrive with an expired token. DBSC probably narrows it, since the browser holds requests while a refresh is in flight, but the draft does not promise one refresh at a time. A provider that allows a reuse grace period, as FusionAuth does, makes it harmless, and that is the recommended setting (see Recommended identity provider settings). The sealed store cannot fix it in the server because nothing is shared between the two requests. A persistent store could, by keeping the previous credential and its replacement for a short window and answering the second request from that record. The `DBSCStore` interface does not include that yet.
- If the provider rotates the refresh token and the refresh response is lost on the way to the browser, the handle in the browser holds a dead token and the next refresh ends the session.
- Each refresh costs two round trips, the `403` and the retry.

## Error model

| Condition | Result |
|-----------|--------|
| `DBSCSettings` built with no encryption keys, or a key that is not 256 bits | `IllegalArgumentException` |
| `DBSC.endpoints` with `boundCookies` empty | `IllegalStateException` |
| `registrationPath` equal to `refreshPath` | `IllegalArgumentException` |
| A `BoundCookie` whose `domain` or `path` does not cover `refreshPath` | `IllegalArgumentException` |
| Sealed handle over 4,096 bytes | `IllegalStateException` from the store |
| Failed proof at either endpoint | Logged at `WARN` with the session `id` and the reason |
| Unreadable handle cookie | Treated as no session |

## Testing

No test browser speaks DBSC, so the tests play the browser. `org.lattejava.web.test.DBSCTestClient` holds an EC or RSA key pair, reads `Secure-Session-Registration` and `Secure-Session-Challenge` from responses, and builds proofs with the `jwt` library.

`src/test/java/org/lattejava/web/tests/dbsc/` covers the package on its own with a stub issuer:

- Offering registration: the header is added to a same-origin navigation or `fetch` of an unbound session, and not to a bound session, a cross-site or same-site request, a subresource such as an image or script, or a request with no session. `begin` adds no header.
- Registration: both algorithms, `jwk` in the header and in the payload, missing or malformed proof, a proof over 8 KB, a `crit` header, a string `iat` accepted, missing `jwk`, weak RSA key, wrong curve, bad signature, stale challenge, a challenge sealed for another session, a refresh challenge presented at registration, a second registration on a bound session, the issuer returning `null` (`400`, session ended) or throwing (`503`, session still unbound), the key stored only after the issuer succeeds, `reissueOnRegistration` off, and the JSON instructions for secure and plain-HTTP localhost requests.
- Refresh: the challenge round trip, a wrong session id, an unbound session, a proof signed by a different key, a stale challenge and an unopenable challenge each answered with a new one, issuer returning `null`, issuer throwing, credential rotation rewriting the handle, the sliding `expiresAt`, and the response headers.
- `DBSCSettings`: a bound cookie whose domain or path does not cover `refreshPath` is rejected.
- `DBSC.begin`: an existing bound or unbound session is removed and replaced with a new `id`.
- `SealedDBSCStore`: round trip, tampering, key rotation, expiry, the size limit, rejection of an unknown format number, and a handle opening under both the `__Host-` and the plain cookie name.
- `BoundValue`: each row of its `read` table, a copied cookie rejected after `lifetime`, a cookie sealed under another name, and reissue through the refresh endpoint.
- `StructuredFields`: escaping, parameters, rejection of malformed strings, and `Secure-Session-Skipped` with several reasons and sessions.
- `OriginChecks`: a cross-origin request carrying `Sec-Secure-Session-Id` is passed through, and one without it is still refused.
- A persistent store double, to prove the endpoints depend only on the interface. It overrides `consumeChallenge`, and the tests replay a proof at each endpoint and expect the second use to be refused.

`src/test/java/org/lattejava/web/tests/oidc/` adds device-bound cases against FusionAuth for `ssr` and `spa`: the callback redirects through the meta-refresh page and the landing page offers registration, an SPA `fetch` is offered registration, the refresh token never appears in a cookie, a bound session refreshes only through the endpoint, replayed cookies from a bound session can neither refresh nor end the session, the one-shot reload for a rejected token and for an absent one, `Secure-Session-Skipped` with each reason, a refresh that returns no new refresh token and the one `WARN` it logs, rotation at registration against the one-time-use kickstart application, a planted handle replaced at login, an unbound session behaving as before, and logout with and without a provider logout endpoint.

## To verify against Chrome before implementing

These decide details above and the draft does not answer them.

1. That the `Lax` handle cookie is sent on a registration request offered from a same-origin navigation or `fetch`, and on a refresh request. Also whether it would have been sent had the offer come on the login callback, to confirm the reason for offering later.
2. Whether those requests carry an `Origin` header, and how Chrome treats a `403` that has no challenge.
3. Where Chrome puts the registration `jwk`, header or payload. The verifier no longer depends on how `iat` is encoded.
4. That Chrome sends ES256 signatures as raw `r||s`, which the example in the draft suggests and the `jwt` library expects.
5. Whether a registration response has to set the bound cookie again, which only matters with `reissueOnRegistration` off.
6. Whether Chrome serializes refreshes for one session, which decides how often the overlapping-refresh limitation bites.
7. Whether plain-HTTP `localhost` works for both endpoints, and which Chrome flags are needed to test without a TPM.
8. Whether a fetch with a body survives the `307` in the `spa` profile.
9. What Chrome does with a second `Secure-Session-Registration` while a registration for the site is in flight, and which key it keeps when two registrations complete.
10. How long `quota_exceeded` lasts, to confirm that sending the user to login is the better answer.
11. That a navigation started by the meta-refresh page after the OIDC callback carries `Sec-Fetch-Site: same-origin`, and that Chrome acts on `Secure-Session-Registration` in a `fetch` response.

## Decisions

| Decision | Outcome | Reason |
|----------|---------|--------|
| Where the code lives | Inside `web`, package marked experimental | A separate artifact creates a module cycle with OIDC and gives no real isolation from draft changes. See Package layout |
| Calling the issuer at registration | `reissueOnRegistration`, default `true` | Cheap for every issuer, and the only way to close the pre-registration window with the sealed store when the issuer rotates. The OIDC docs recommend one-time-use refresh tokens so that it does |
| A bound session whose browser cannot refresh | Sent to login, never downgraded to an unbound refresh | An unbound refresh honors the credential without a device signature, which is what a thief with copied cookies needs. Login is usually a silent redirect |
| `Secure-Session-Skipped` | Unavailable page for `unreachable` and `server_error`, login for `quota_exceeded` and unknown reasons | The first two are temporary failures of our endpoint. The quota may last longer than a user will wait |
| When registration is offered | On same-origin navigations and `fetch` requests of an unbound session, not on the login response. The OIDC callback redirects through the meta-refresh page so the landing page qualifies | A registration offered on the OIDC callback can be sent cross-site, without the handle. `fetch` is included so SPAs bind |
| Middleware order | `OriginChecks` passes requests carrying `Sec-Secure-Session-Id` | A bare `403` on a refresh loops in the browser, and only the browser can set that header |

## Out of scope

Each item says what it is, what leaving it out costs, and whether it is expected later.

| Item | What it is | Cost of leaving it out | Status |
|------|------------|------------------------|--------|
| `none` algorithm | A proof with no signature | Nothing. It proves no possession of a key | Not planned |
| `authorization` registration parameter | A value the server puts in the registration header that the browser echoes back in an `Authorization` header and in the proof, so the registration request can be tied to a login without cookies | Nothing here, because the handle cookie already ties registration to the login | Not planned unless a cookie-less registration is needed |
| `provider_key`, `provider_session_id`, `provider_url` | Lets an application's session reuse the device key the user already registered with the identity provider, so both are bound to one key | Each application registers its own key. The identity provider's own session is only protected if the provider implements DBSC itself | Future. Needs provider support and the draft's federation work, which the Chrome team lists as roadmap |
| `include_site` across hosts | By default a session covers one origin. With `include_site` it covers every host under the registrable domain, which is needed to protect a cookie set with `Domain=example.com` and shared by `app.example.com` and `api.example.com`. When the host that registers is not the bare domain, the bare domain must publish `/.well-known/device-bound-sessions` listing the origins allowed to register | A cookie shared across subdomains cannot be bound. `includeSite` works today only when the application is served from the registrable domain itself. `web` writes host-only cookies by default, so most applications are unaffected | Future, when someone has a shared-domain cookie. The well-known document may have to be served by a different application |
| `allowed_refresh_initiators` | A list of other hosts whose requests to this application are allowed to trigger a refresh. Without it only same-origin requests do | A request started by another site arrives without a fresh cookie. Navigations are handled by the one-shot reload. Credentialed `fetch` calls from another site are not, and get `401` once the cookie expires | Future, if cross-site API callers need it |
| Single-use challenges with the sealed store | Rejecting a challenge that has been answered once, without server state | A proof captured together with the handle cookie can be replayed for up to `challengeLifetime`. Persistent stores get single use through `consumeChallenge` and should implement it | Not possible without state |
| Proactive challenges | Sending `Secure-Session-Challenge` on ordinary responses so the browser already holds one and skips the `403` | Each refresh costs two round trips where one would do. To help, a challenge would have to stay valid for as long as the cookie, which weakens freshness | Future tuning once real refresh latency is measured |
| Persistent `DBSCStore` | A store backed by a database | No server-side revocation, and the overlapping-refresh and pre-registration gaps stay open | Future. `web` has no database dependency; the interface is the seam for one |
| `api` profile | Bearer-token clients | Nothing. DBSC binds cookies in a browser and these clients have neither | Not applicable |
| `OIDC.custom` | The escape hatch that takes a reader, writer, and challenge as given | A custom profile has to wrap its own pieces in the device-bound classes by hand | Could be added if asked for |
| Structured-fields codec in `http` | A full RFC 9651 parser and serializer | Nothing for DBSC, which needs four shapes | Future, when a second header needs it |
| Refreshing on an expired access cookie | Today the access cookie's `Max-Age` equals the token's lifetime, and `Authentication` sends a request with no access cookie to login without trying the refresh token. The refresh token is used only when the access cookie is present but rejected | Unbound sessions keep that behavior. Bound sessions are unaffected, because the browser refreshes before the cookie is missing | Separate change to the OIDC module, unrelated to DBSC |
