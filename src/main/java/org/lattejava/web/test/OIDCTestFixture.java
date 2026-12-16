/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.test;

import module java.base;
import module java.net.http;
import module org.lattejava.http;
import module org.lattejava.json;
import module org.lattejava.web;

import org.lattejava.web.oidc.BrowserSettings;
import org.lattejava.web.oidc.internal.*;

/**
 * Test fixture that logs a user in and out against a real OpenID Connect provider so tests can drive a running
 * {@link Web} application as an authenticated user.
 * <p>
 * The fixture walks the OAuth2 authorization-code flow against {@link OIDCConfig#authorizeEndpoint()} as a browser
 * would, exchanges the resulting code at {@link OIDCConfig#tokenEndpoint()}, and stores the issued tokens in the
 * {@link WebTest}'s cookie jar. The cookies are the ones {@link BrowserSettings#tokenWriter()} writes, so they carry
 * the names the application is configured with. Subsequent requests through the same {@link WebTest} are authenticated
 * as the logged-in user. {@link #logout()} removes those cookies from the jar.
 * <p>
 * One fixture represents one OAuth client, identified by {@link OIDCConfig#clientId()} on every request. Confidential
 * clients ({@link OIDCConfig#publicClient()} is {@code false}, the default) authenticate the token exchange with HTTP
 * Basic and {@link OIDCConfig#clientSecret()}; public clients send {@code client_id} in the form body. PKCE is used in
 * both modes. Construct one {@code OIDCConfig} and {@code OIDCTestFixture} per client.
 * <p>
 * The redirect URI is supplied per {@link #login} call. The two-arg overload defaults to
 * {@code http://localhost:<webTest.port><browser.callbackPath()>} for the SSR web-app case; the three-arg overload
 * takes an explicit URI so the fixture can drive flows whose registered redirect is a loopback
 * ({@code http://127.0.0.1:PORT/...}, RFC 8252) or a custom scheme ({@code myapp://callback}).
 * <p>
 * The provider is assumed to already be running and configured to accept the client identified by
 * {@link OIDCConfig#clientId()}.
 *
 * @author Brian Pontarelli
 */
public class OIDCTestFixture {
  private final BrowserSettings browser;
  private final OIDCConfig config;
  private final WebTest webTest;

  /**
   * Creates a new fixture with default {@link BrowserSettings}.
   *
   * @param webTest The test client whose cookie jar will hold auth cookies after a successful {@link #login}.
   * @param config  The OIDC configuration for the client under test.
   */
  public OIDCTestFixture(WebTest webTest, OIDCConfig config) {
    this(webTest, config, BrowserSettings.builder().build());
  }

  /**
   * Creates a new fixture bound to the given test client, OIDC configuration, and browser settings.
   *
   * @param webTest The test client whose cookie jar will hold auth cookies after a successful {@link #login}.
   * @param config  The OIDC configuration for the client under test.
   * @param browser The browser settings. {@link BrowserSettings#callbackPath()} builds the default redirect URI and
   *                {@link BrowserSettings#tokenWriter()} writes the auth cookies.
   */
  public OIDCTestFixture(WebTest webTest, OIDCConfig config, BrowserSettings browser) {
    this.webTest = webTest;
    this.config = config;
    this.browser = browser;
  }

  private static String formEncode(Map<String, String> form) {
    return form.entrySet()
               .stream()
               .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "="
                   + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
               .reduce((a, b) -> a + "&" + b)
               .orElse("");
  }

  private static Map<String, String> parseQuery(String query) {
    Map<String, String> out = new LinkedHashMap<>();
    if (query == null || query.isEmpty()) {
      return out;
    }
    for (String pair : query.split("&")) {
      int eq = pair.indexOf('=');
      String k = eq >= 0 ? pair.substring(0, eq) : pair;
      String v = eq >= 0 ? pair.substring(eq + 1) : "";
      out.put(URLDecoder.decode(k, StandardCharsets.UTF_8),
          URLDecoder.decode(v, StandardCharsets.UTF_8));
    }
    return out;
  }

  private static Result walkRedirects(HttpClient client, URI current, HttpResponse<String> res, String redirectURI) throws Exception {
    String location = null;
    while (res.statusCode() / 100 == 3) {
      location = res.headers().firstValue("Location").orElse(null);
      if (location == null) {
        throw new IllegalStateException("Redirect with no Location at [" + current + "] status=[" + res.statusCode() + "]");
      }

      URI next = current.resolve(location);
      if (next.toString().startsWith(redirectURI)) {
        String code = parseQuery(next.getRawQuery()).get("code");
        if (code == null) {
          throw new IllegalStateException("OIDC authorize landed at [" + next + "] without a code");
        }
        return new Result(code, null, 0);
      }

      current = next;
      res = client.send(HttpRequest.newBuilder(current).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    return new Result(null, location, res.statusCode());
  }

  /**
   * Walks the OAuth2 authorization-code flow with the redirect URI defaulted to
   * {@code http://localhost:<webTest.port><browser.callbackPath()>}, the SSR web-app case. Equivalent to
   * {@link #login(String, String, String)} with that URI.
   *
   * @param email    The user's email address.
   * @param password The user's password.
   * @return The issued tokens. The refresh token, id token, and {@code expiresIn} may be {@code null} if the provider
   *     omits them.
   * @throws Exception if the OAuth flow or token exchange fails.
   */
  public Tokens login(String email, String password) throws Exception {
    return login(email, password, "http://localhost:" + webTest.port + browser.callbackPath());
  }

  /**
   * Walks the OAuth2 authorization-code flow against the configured provider for the given user with an explicit
   * redirect URI, exchanges the resulting code for tokens, stores those tokens as cookies in the {@link WebTest} cookie
   * jar, and returns them. Subsequent requests through the test client are authenticated as the user. Callers that
   * need the raw tokens (for example, for an {@code Authorization: Bearer} header in a CLI simulation) can use the
   * returned {@link Tokens}.
   *
   * @param email       The user's email address.
   * @param password    The user's password.
   * @param redirectURI The redirect URI registered for {@link OIDCConfig#clientId()}. The fixture stops walking
   *                    redirects as soon as a {@code Location} header points at this URI and parses the code from the
   *                    query string; it is also sent verbatim as {@code redirect_uri} on the token exchange.
   * @return The issued tokens. The refresh token, id token, and {@code expiresIn} may be {@code null} if the provider
   *     omits them.
   * @throws Exception if the OAuth flow or token exchange fails.
   */
  public Tokens login(String email, String password, String redirectURI) throws Exception {
    AuthorizationCode auth = fetchAuthorizationCode(email, password, redirectURI);

    Map<String, String> form = new LinkedHashMap<>();
    form.put("grant_type", "authorization_code");
    form.put("code", auth.code());
    form.put("redirect_uri", redirectURI);
    form.put("code_verifier", auth.state());

    Tools.TokenEndpointResponse res = Tools.postToken(config, form);
    if (res.statusCode() != 200) {
      throw new IllegalStateException("OIDC token exchange failed [" + res.statusCode() + "]: [" + res.body() + "]");
    }

    var tokens = TokensJSON.fromJSON(res.body());
    if (tokens.accessToken() == null) {
      throw new IllegalStateException("OIDC token response missing [access_token]: [" + res.body() + "]");
    }

    // The application's own writer produces the cookies, so the jar holds what a browser would after a real login.
    var cookieResponse = new HTTPResponse();
    browser.tokenWriter().write(new HTTPRequest(), cookieResponse, tokens);
    cookieResponse.getCookies().forEach(webTest.cookies::add);

    return tokens;
  }

  /**
   * Removes all OIDC auth cookies (access, refresh, id) from the {@link WebTest} cookie jar so subsequent requests
   * through the test client are unauthenticated.
   */
  public void logout() {
    var res = new HTTPResponse();
    browser.tokenWriter().clear(new HTTPRequest(), res);
    res.getCookies().forEach(cookie -> webTest.cookies.cookies.remove(cookie.name));
  }

  /**
   * Drives the provider's hosted-login OAuth2 authorize flow as a browser would, then returns the resulting
   * authorization code along with the {@code state} value (also the PKCE code verifier under Latte's single-value
   * scheme). Exposed to subclasses for fixtures that need the issued code without performing the token exchange.
   *
   * @param email       The user's email.
   * @param password    The user's password.
   * @param redirectURI The redirect URI registered for {@link OIDCConfig#clientId()}; the walker stops as soon as a
   *                    {@code Location} header points at this URI and parses the code from the query string.
   * @return The issued authorization code and the state used to obtain it.
   * @throws Exception if a request to the provider fails or the authorize chain does not end at {@code redirectURI}.
   */
  protected AuthorizationCode fetchAuthorizationCode(String email, String password, String redirectURI) throws Exception {
    byte[] stateBytes = new byte[22];
    new SecureRandom().nextBytes(stateBytes);
    String state = HexFormat.of().formatHex(stateBytes);
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(state.getBytes(StandardCharsets.UTF_8));
    String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest);

    Map<String, String> oauthParams = new LinkedHashMap<>();
    oauthParams.put("client_id", config.clientId());
    oauthParams.put("redirect_uri", redirectURI);
    oauthParams.put("response_type", "code");
    oauthParams.put("scope", String.join(" ", config.scopes()));
    oauthParams.put("state", state);
    oauthParams.put("code_challenge", challenge);
    oauthParams.put("code_challenge_method", "S256");

    HttpClient client = HttpClient.newBuilder()
                                  .cookieHandler(new CookieManager())
                                  .followRedirects(HttpClient.Redirect.NEVER)
                                  .build();

    URI authorize = config.authorizeEndpoint();
    URI current = URI.create(authorize + "?" + formEncode(oauthParams));
    HttpResponse<String> res = client.send(HttpRequest.newBuilder(current).GET().build(), HttpResponse.BodyHandlers.ofString());

    Result result = walkRedirects(client, current, res, redirectURI);
    if (result.code() != null) {
      return new AuthorizationCode(result.code(), state);
    }

    Map<String, String> postForm = new LinkedHashMap<>(oauthParams);
    postForm.put("loginId", email);
    postForm.put("password", password);
    current = authorize;
    res = client.send(HttpRequest.newBuilder(current)
                                 .header("Content-Type", "application/x-www-form-urlencoded")
                                 .POST(HttpRequest.BodyPublishers.ofString(formEncode(postForm)))
                                 .build(),
        HttpResponse.BodyHandlers.ofString());

    result = walkRedirects(client, current, res, redirectURI);
    if (result.code() != null) {
      return new AuthorizationCode(result.code(), state);
    }

    throw new IllegalStateException("OIDC authorize chain did not land at [" + redirectURI + "]. The last redirect was [" + result.lastLocation() + "] with status [" + result.lastStatusCode() + "]");
  }

  /**
   * Output of the authorize step. {@code state} doubles as the PKCE code-verifier under Latte's single-value scheme.
   */
  public record AuthorizationCode(String code, String state) {
  }

  /**
   * Where a redirect walk stopped: the authorization code when the chain reached the redirect URI, otherwise the last
   * {@code Location} and status code.
   */
  public record Result(String code, String lastLocation, int lastStatusCode) {
  }
}
