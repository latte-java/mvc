/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.oidc;

import module java.base;
import module java.net.http;
import module org.lattejava.http;
import module org.lattejava.web;
import module org.testng;

import static org.lattejava.web.tests.oidc.FusionAuthFixture.*;
import static org.testng.Assert.*;

public class CallbackTest extends BaseOIDCTest {
  private static final int MOCK_PORT = 9099;

  private static final String TOKEN_RESPONSE = """
      {
        "access_token": "{{accessToken}}",
        "id_token": "{{idToken}}",
        "expires_in": 3600
      }""";

  private static void assertAuthCookies(HttpResponse<String> res) {
    Cookie access = getCookie(res, "access_token");
    assertNotNull(access, "Expected access_token cookie");
    assertTrue(access.isHttpOnly(), "access_token should be HttpOnly");
    assertExpiresIn(access.getMaxAge());

    Cookie id = getCookie(res, "id_token");
    assertNotNull(id, "Expected id_token cookie");
    assertFalse(id.isHttpOnly(), "id_token should not be HttpOnly (SPA reads claims)");
    assertExpiresIn(id.getMaxAge());

    Cookie refresh = getCookie(res, "refresh_token");
    assertNotNull(refresh, "Expected refresh_token cookie");
    assertTrue(refresh.isHttpOnly(), "refresh_token should be HttpOnly");
    assertEquals(refresh.getMaxAge(), Long.valueOf(Duration.ofDays(30).toSeconds()));
  }

  private static void assertLoginStateCleared(HttpResponse<String> res) {
    for (String name : List.of("oidc_state", "oidc_return_to")) {
      Cookie c = getCookie(res, name);
      assertNotNull(c, "Expected clear-cookie for [" + name + "]");
      assertEquals(c.getMaxAge(), Long.valueOf(0L), "Expected Max-Age=0 for [" + name + "]");
    }
  }

  private static void assertExpiresIn(Long actual) {
    assertNotNull(actual);
    assertTrue(actual >= 3600L - 5 && actual <= 3600L,
        "Expected Max-Age within 5s of [" + 3600L + "], got [" + actual + "]");
  }

  private static void assertOIDCErrorRedirect(HttpResponse<String> res, String expectedCode, String expectedDescription) {
    assertEquals(res.statusCode(), 302);
    String location = res.headers().firstValue("Location").orElseThrow();
    assertTrue(location.startsWith("/?oidc_error="), "Expected /?oidc_error=... got [" + location + "]");
    Map<String, String> params = parseQuery(URI.create(location).getRawQuery());
    assertEquals(params.get("oidc_error"), expectedCode);
    assertEquals(params.get("oidc_error_description"), expectedDescription);
  }

  /**
   * Builds session endpoints for the standard app that discover everything from FusionAuth, so ID and access tokens
   * verify against its real keys, but exchange the code at the given token endpoint.
   */
  private static Middleware sessionEndpointsWithTokenEndpoint(URI tokenEndpoint) {
    return OIDC.sessionEndpoints(OIDCConfig.builder()
                                           .issuer(STANDARD_ISSUER)
                                           .clientId(STANDARD_APP_ID)
                                           .clientSecret(STANDARD_APP_SECRET)
                                           .tokenEndpoint(tokenEndpoint)
                                           .build());
  }

  @DataProvider
  public static Object[][] unverifiedTokenResponses() {
    UnaryOperator<String> asIssued = UnaryOperator.identity();
    return new Object[][]{
        {"ID token altered after signing", (UnaryOperator<String>) ForgedTokens::alterSubject, asIssued, "invalid_id_token", "Invalid ID token"},
        {"ID token signed by a foreign key", (UnaryOperator<String>) ForgedTokens::signWithForeignKey, asIssued, "invalid_id_token", "Invalid ID token"},
        {"ID token unsigned", (UnaryOperator<String>) ForgedTokens::unsigned, asIssued, "invalid_id_token", "Invalid ID token"},
        {"access token altered after signing", asIssued, (UnaryOperator<String>) ForgedTokens::alterSubject, "invalid_access_token", "Invalid access token"},
        {"access token signed by a foreign key", asIssued, (UnaryOperator<String>) ForgedTokens::signWithForeignKey, "invalid_access_token", "Invalid access token"}
    };
  }

  /**
   * Starts a login at the app, signs in at FusionAuth with the authorize URL the app produced, and returns what the
   * browser would hold when FusionAuth redirects back.
   */
  private static BrowserLogin loginAtIdP() throws Exception {
    HttpResponse<String> login = get("/login", null);
    URI authorize = URI.create(login.headers().firstValue("Location").orElseThrow());
    Map<String, String> form = new LinkedHashMap<>(parseQuery(authorize.getRawQuery()));
    form.put("loginId", USER_EMAIL);
    form.put("password", DEFAULT_PASSWORD);
    String body = form.entrySet()
                      .stream()
                      .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                      .collect(Collectors.joining("&"));

    try (HttpClient client = HttpClient.newBuilder()
                                       .cookieHandler(new CookieManager())
                                       .followRedirects(HttpClient.Redirect.NEVER)
                                       .build()) {
      URI current = URI.create(authorize.toString().substring(0, authorize.toString().indexOf('?')));
      HttpResponse<String> res = client.send(HttpRequest.newBuilder(current)
                                                        .header("Content-Type", "application/x-www-form-urlencoded")
                                                        .POST(HttpRequest.BodyPublishers.ofString(body))
                                                        .build(), HttpResponse.BodyHandlers.ofString());
      for (int i = 0; i < 10 && res.statusCode() / 100 == 3; i++) {
        current = current.resolve(res.headers().firstValue("Location").orElseThrow());
        if (current.toString().startsWith(BASE_URL + "/oidc/return")) {
          Map<String, String> params = parseQuery(current.getRawQuery());
          return new BrowserLogin(params.get("code"), params.get("state"), getCookie(login, "oidc_state").getValue());
        }

        res = client.send(HttpRequest.newBuilder(current).GET().build(), HttpResponse.BodyHandlers.ofString());
      }

      throw new IllegalStateException("The login did not return to the app. The last status was [" + res.statusCode() + "] at [" + current + "]");
    }
  }

  @Test
  public void blankCode_redirectsToLandingWithOIDCError() throws Exception {
    // Use case: A callback with a valid state but an empty code redirects to the landing page with a missing-code
    // error.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.start(PORT);

      HttpResponse<String> res = get("/oidc/return?state=abc&code=", "oidc_state=abc");
      assertOIDCErrorRedirect(res, "missing_code", "Missing authorization code");
    }
  }

  @Test
  public void errorQueryParam_clearsCookies_redirectsToLanding_withOIDCErrorParam() throws Exception {
    // Use case: A callback carrying an IdP error redirects to the landing page with that error passed through and
    // clears every auth and login-state cookie.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.start(PORT);

      HttpResponse<String> res = get("/oidc/return?error=access_denied&error_description=user+cancelled",
          "oidc_state=abc; oidc_return_to=" + BASE_URL + "/somewhere");
      assertOIDCErrorRedirect(res, "access_denied", "user cancelled");

      for (String name : List.of("access_token", "id_token", "refresh_token", "oidc_state", "oidc_return_to")) {
        Cookie c = getCookie(res, name);
        assertNotNull(c, "Expected clear-cookie for [" + name + "]");
        assertEquals(c.getMaxAge(), Long.valueOf(0L), "Expected Max-Age=0 for [" + name + "]");
      }
    }
  }

  @Test
  public void loginThroughApp_callbackExchangesCodeWithCookieVerifier() throws Exception {
    // Use case: A login that starts at the app's login path and returns from the IdP completes, because the callback
    // sends the PKCE verifier from the state cookie.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.start(PORT);

      BrowserLogin login = loginAtIdP();
      HttpResponse<String> res = get("/oidc/return?code=" + login.code() + "&state=" + login.state(),
          "oidc_state=" + login.stateCookie());
      assertEquals(res.statusCode(), 302);
      assertEquals(res.headers().firstValue("Location").orElse(null), "/");

      assertAuthCookies(res);
    }
  }

  @Test
  public void loginThroughApp_callbackURLAloneCannotRedeemCode() throws Exception {
    // Use case: Someone who sees the callback URL, and so holds the code and the state, cannot redeem the code even
    // with the client secret, because the PKCE verifier is not the state.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.start(PORT);

      BrowserLogin login = loginAtIdP();
      String form = "grant_type=authorization_code"
          + "&code=" + URLEncoder.encode(login.code(), StandardCharsets.UTF_8)
          + "&redirect_uri=" + URLEncoder.encode(BASE_URL + "/oidc/return", StandardCharsets.UTF_8)
          + "&code_verifier=" + login.state();
      String basic = Base64.getEncoder().encodeToString((STANDARD_APP_ID + ":" + STANDARD_APP_SECRET).getBytes(StandardCharsets.UTF_8));
      try (HttpClient client = HttpClient.newHttpClient()) {
        HttpResponse<String> token = client.send(
            HttpRequest.newBuilder(URI.create(STANDARD_ISSUER.replace("/" + STANDARD_TENANT_ID, "") + "/oauth2/token"))
                       .header("Authorization", "Basic " + basic)
                       .header("Content-Type", "application/x-www-form-urlencoded")
                       .POST(HttpRequest.BodyPublishers.ofString(form))
                       .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(token.statusCode(), 400);
        assertFalse(token.body().contains("access_token"), "The token endpoint issued tokens");
      }
    }
  }

  @Test
  public void missingCodeQueryParam_redirectsToLandingWithOIDCError() throws Exception {
    // Use case: A callback with a valid state but no code redirects to the landing page with a missing-code error.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.start(PORT);

      HttpResponse<String> res = get("/oidc/return?state=abc", "oidc_state=abc");
      assertOIDCErrorRedirect(res, "missing_code", "Missing authorization code");
    }
  }

  @Test
  public void missingStateCookie_redirectsToLandingWithOIDCError() throws Exception {
    // Use case: A callback without a state cookie to compare against redirects to the landing page with an
    // invalid-state error.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.start(PORT);

      HttpResponse<String> res = get("/oidc/return?state=abc&code=xyz", null);
      assertOIDCErrorRedirect(res, "invalid_state", "Invalid state");
    }
  }

  @Test
  public void stateCookieMismatch_redirectsToLandingWithOIDCError() throws Exception {
    // Use case: A callback whose state doesn't match the state cookie redirects to the landing page with an
    // invalid-state error.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.start(PORT);

      HttpResponse<String> res = get("/oidc/return?state=abc&code=xyz", "oidc_state=different");
      assertOIDCErrorRedirect(res, "invalid_state", "Invalid state");
    }
  }

  @Test
  public void successfulCodeExchange_ignoresReturnToCookieForAnotherHost() throws Exception {
    // Use case: A successful code exchange whose return-to cookie holds anything but a path, including a full URL on
    // this application's own origin, redirects to the default landing page instead.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.start(PORT);

      for (String evil : List.of("https://evil.example/phish", "//evil.example/phish", BASE_URL + ".evil.example/phish", BASE_URL + "/dashboard")) {
        var auth = FIXTURE.fetchAuthorizationCode(USER_EMAIL, DEFAULT_PASSWORD, BASE_URL + "/oidc/return");

        HttpResponse<String> res = get("/oidc/return?code=" + auth.code() + "&state=" + auth.state(),
            "oidc_state=" + auth.state() + "; oidc_return_to=" + evil);
        assertEquals(res.statusCode(), 302);
        assertEquals(res.headers().firstValue("Location").orElse(null), "/", "Unexpected redirect for [" + evil + "]");
        assertAuthCookies(res);
      }
    }
  }

  @Test
  public void successfulCodeExchange_redirectsToReturnToCookie_whenSet() throws Exception {
    // Use case: A successful code exchange sets the auth cookies and redirects to the path saved in the return-to
    // cookie, query string included.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.start(PORT);

      var auth = FIXTURE.fetchAuthorizationCode(USER_EMAIL, DEFAULT_PASSWORD, BASE_URL + "/oidc/return");

      HttpResponse<String> res = get("/oidc/return?code=" + auth.code() + "&state=" + auth.state(),
          "oidc_state=" + auth.state() + "; oidc_return_to=/dashboard?tab=billing");
      assertEquals(res.statusCode(), 302);
      assertEquals(res.headers().firstValue("Location").orElse(null), "/dashboard?tab=billing");

      assertAuthCookies(res);
      assertLoginStateCleared(res);
    }
  }

  @Test
  public void successfulCodeExchange_setsAuthCookies_andRedirectsToPostLoginLanding() throws Exception {
    // Use case: A successful code exchange with no saved return-to URL sets the auth cookies and redirects to the
    // default landing page.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.start(PORT);

      var auth = FIXTURE.fetchAuthorizationCode(USER_EMAIL, DEFAULT_PASSWORD, BASE_URL + "/oidc/return");

      HttpResponse<String> res = get("/oidc/return?code=" + auth.code() + "&state=" + auth.state(),
          "oidc_state=" + auth.state());
      assertEquals(res.statusCode(), 302);
      assertEquals(res.headers().firstValue("Location").orElse(null), "/");

      assertAuthCookies(res);
      assertLoginStateCleared(res);
    }
  }

  @Test
  public void tokenEndpointReturnsBadIDToken_redirectsWithInvalidIDTokenError() throws Exception {
    // Use case: A token response with an undecodable ID token redirects to the landing page with an invalid-ID-token
    // error.
    try (MockIdP mock = new MockIdP(MOCK_PORT)) {
      var mockConfig = OIDCConfig.builder()
                                 .issuer(mock.issuer())
                                 .clientId("c")
                                 .clientSecret("s")
                                 .build();
      Middleware mockSessionEndpoints = OIDC.sessionEndpoints(mockConfig);
      mock.onTokenEndpoint(200, "{\"access_token\":\"opaque\",\"id_token\":\"not.a.jwt\",\"expires_in\":3600}");

      try (var web = new Web()) {
        web.install(mockSessionEndpoints);
        web.start(PORT);

        HttpResponse<String> res = get("/oidc/return?code=code&state=abc", "oidc_state=abc");
        assertOIDCErrorRedirect(res, "invalid_id_token", "Invalid ID token");
      }
    }
  }

  @Test
  public void tokenEndpointReturnsMissingTokens_redirectsWithTokenExchangeFailedError() throws Exception {
    // Use case: A token response missing its tokens redirects to the landing page with a token-exchange-failed error.
    try (MockIdP mock = new MockIdP(MOCK_PORT)) {
      var mockConfig = OIDCConfig.builder()
                                 .issuer(mock.issuer())
                                 .clientId("c")
                                 .clientSecret("s")
                                 .build();
      Middleware mockSessionEndpoints = OIDC.sessionEndpoints(mockConfig);
      mock.onTokenEndpoint(200, "{\"expires_in\":3600}");

      try (var web = new Web()) {
        web.install(mockSessionEndpoints);
        web.start(PORT);

        HttpResponse<String> res = get("/oidc/return?code=code&state=abc", "oidc_state=abc");
        assertOIDCErrorRedirect(res, "token_exchange_failed", "Token exchange failed");
      }
    }
  }

  @Test
  public void tokenEndpointReturnsNon2xx_redirectsWithTokenExchangeFailedError() throws Exception {
    // Use case: A token endpoint that rejects the code exchange causes a redirect to the landing page with a
    // token-exchange-failed error.
    try (MockIdP mock = new MockIdP(MOCK_PORT)) {
      var mockConfig = OIDCConfig.builder()
                                 .issuer(mock.issuer())
                                 .clientId("c")
                                 .clientSecret("s")
                                 .build();
      Middleware mockSessionEndpoints = OIDC.sessionEndpoints(mockConfig);
      mock.onTokenEndpoint(400, "{\"error\":\"invalid_request\"}");

      try (var web = new Web()) {
        web.install(mockSessionEndpoints);
        web.start(PORT);

        HttpResponse<String> res = get("/oidc/return?code=code&state=abc", "oidc_state=abc");
        assertOIDCErrorRedirect(res, "token_exchange_failed", "Token exchange failed");
      }
    }
  }


  @Test
  public void tokenEndpointReturnsNonJSON_redirectsWithTokenExchangeFailedError() throws Exception {
    // Use case: A token endpoint that answers 200 with a body that isn't JSON, such as a proxy's error page, redirects
    // to the landing page with a token-exchange-failed error and clears the login state.
    try (MockIdP mock = new MockIdP(MOCK_PORT)) {
      mock.onTokenEndpoint(200, """
          <html><body>Service temporarily unavailable</body></html>""");

      try (var web = new Web()) {
        web.install(sessionEndpointsWithTokenEndpoint(URI.create(mock.issuer() + "/oauth2/token")));
        web.start(PORT);

        HttpResponse<String> res = get("/oidc/return?code=code&state=abc", "oidc_state=abc; oidc_return_to=/dashboard");
        assertOIDCErrorRedirect(res, "token_exchange_failed", "Token exchange failed");
        assertLoginStateCleared(res);
      }
    }
  }
  @Test
  public void tokenEndpointUnreachable_redirectsWithTokenExchangeFailedError() throws Exception {
    // Use case: A code exchange that can't reach the token endpoint redirects to the landing page with a
    // token-exchange-failed error and clears the login state.
    int closedPort;
    try (var socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }

    try (var web = new Web()) {
      web.install(sessionEndpointsWithTokenEndpoint(URI.create("http://localhost:" + closedPort + "/oauth2/token")));
      web.start(PORT);

      HttpResponse<String> res = get("/oidc/return?code=code&state=abc", "oidc_state=abc; oidc_return_to=/dashboard");
      assertOIDCErrorRedirect(res, "token_exchange_failed", "Token exchange failed");
      assertLoginStateCleared(res);
    }
  }

  @Test(dataProvider = "unverifiedTokenResponses")
  public void tokenResponseFailsVerification_redirectsWithError(String forgery, UnaryOperator<String> forgeIDToken,
                                                                UnaryOperator<String> forgeAccessToken,
                                                                String expectedCode, String expectedDescription)
      throws Exception {
    // Use case: A token response whose ID token, or whose access token when access tokens are validated, doesn't
    // verify against the issuer's keys redirects to the landing page with the matching error, clears the login state
    // and sets no auth cookies.
    Tokens tokens = FIXTURE.login(USER_EMAIL, DEFAULT_PASSWORD);

    try (MockIdP mock = new MockIdP(MOCK_PORT)) {
      // The token endpoint returns the issued tokens with one of them forged.
      mock.onTokenEndpoint(200, TOKEN_RESPONSE.replace("{{accessToken}}", forgeAccessToken.apply(tokens.accessToken()))
                                              .replace("{{idToken}}", forgeIDToken.apply(tokens.idToken())));

      try (var web = new Web()) {
        web.install(sessionEndpointsWithTokenEndpoint(URI.create(mock.issuer() + "/oauth2/token")));
        web.start(PORT);

        HttpResponse<String> res = get("/oidc/return?code=code&state=abc", "oidc_state=abc; oidc_return_to=/dashboard");
        assertOIDCErrorRedirect(res, expectedCode, expectedDescription);
        assertLoginStateCleared(res);
        for (String name : List.of("access_token", "id_token", "refresh_token")) {
          assertEquals(getCookie(res, name).getMaxAge(), Long.valueOf(0L), forgery + ": expected [" + name + "] cleared");
        }
      }
    }
  }

  private record BrowserLogin(String code, String state, String stateCookie) {
  }
}
