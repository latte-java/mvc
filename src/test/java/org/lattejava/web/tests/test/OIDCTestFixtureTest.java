/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.test;

import module java.base;
import module org.lattejava.http;
import module org.lattejava.jwt;
import module org.lattejava.web;
import module org.lattejava.web.tests;
import module org.testng;

import org.lattejava.web.tests.oidc.*;

import static org.testng.Assert.*;

public class OIDCTestFixtureTest extends BaseWebTest {
  // Default cookie names from BrowserSettings.Builder defaults
  private static final String ACCESS_COOKIE = "access_token";
  private static final String ID_COOKIE = "id_token";
  private static final String NO_ACCESS_TOKEN_RESPONSE = """
      {"token_type":"Bearer"}""";
  private static final String REFRESH_COOKIE = "refresh_token";
  private static final String REJECTED_TOKEN_RESPONSE = """
      {"error":"invalid_grant"}""";

  private static OIDC<String> ssr;
  private static Middleware sessionEndpoints;
  private static OIDCConfig oidcConfig;

  @DataProvider
  public static Object[][] loginFailures() {
    String callback = BASE_URL + "/oidc/return";
    return new Object[][]{
        {"/authorize/no-location", "/token/unreached", "Redirect with no Location at [" + BASE_URL + "/hop] status=[302]"},
        {"/authorize/no-code", "/token/unreached", "OIDC authorize landed at [" + callback + "?error=access_denied] without a code"},
        {"/authorize/login-page", "/token/unreached", "OIDC authorize chain did not land at [" + callback + "]. The last redirect was [/login] with status [200]"},
        {"/authorize/code", "/token/rejected", "OIDC token exchange failed [400]: [" + REJECTED_TOKEN_RESPONSE + "]"},
        {"/authorize/code", "/token/no-access-token", "OIDC token response missing [access_token]: [" + NO_ACCESS_TOKEN_RESPONSE + "]"},
    };
  }

  @BeforeClass
  public static void setupOIDC() {
    oidcConfig = OIDCConfig.builder()
                           .issuer(FusionAuthFixture.STANDARD_ISSUER)
                           .clientId(FusionAuthFixture.STANDARD_APP_ID)
                           .clientSecret(FusionAuthFixture.STANDARD_APP_SECRET)
                           .build();
    ssr = OIDC.ssr(oidcConfig, JWT::subject);
    sessionEndpoints = OIDC.sessionEndpoints(oidcConfig);
  }

  private static void redirect(HTTPResponse res, String location) {
    res.setStatus(302);
    res.setHeader("Location", location);
  }

  @Test
  public void login_populatesAuthCookies() throws Exception {
    // Use case: Logging in through the fixture against FusionAuth leaves non-blank access, ID and refresh token cookies
    // in the WebTest cookie jar.
    var webTest = new WebTest(PORT);
    var fixture = new OIDCTestFixture(webTest, oidcConfig);

    fixture.login(FusionAuthFixture.USER_EMAIL, FusionAuthFixture.DEFAULT_PASSWORD);

    Cookie accessToken = webTest.cookies.get(ACCESS_COOKIE);
    Cookie idToken = webTest.cookies.get(ID_COOKIE);
    Cookie refreshToken = webTest.cookies.get(REFRESH_COOKIE);

    assertNotNull(accessToken, "Expected access_token cookie in jar");
    assertNotNull(idToken, "Expected id_token cookie in jar");
    assertNotNull(refreshToken, "Expected refresh_token cookie in jar");
    assertFalse(accessToken.value.isBlank());
    assertFalse(idToken.value.isBlank());
    assertFalse(refreshToken.value.isBlank());
  }

  @Test
  public void login_customCookieNames_thenLogout() throws Exception {
    // Use case: An app with renamed token cookies logs in through the fixture. The jar holds the renamed cookies and no
    // default names, a protected route accepts them, and logout() empties the jar.
    BrowserSettings browser = BrowserSettings.builder()
                                             .accessTokenCookieName("__Host-access_token")
                                             .idTokenCookieName("__Host-id_token")
                                             .refreshTokenCookieName("__Host-refresh_token")
                                             .build();
    try (var web = new Web()) {
      web.prefix("/protected", p -> {
        p.install(OIDC.ssr(oidcConfig, browser, JWT::subject).authenticated());
        p.get("/me", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      var webTest = new WebTest(PORT);
      var fixture = new OIDCTestFixture(webTest, oidcConfig, browser);
      fixture.login(FusionAuthFixture.USER_EMAIL, FusionAuthFixture.DEFAULT_PASSWORD);

      assertEquals(webTest.cookies.cookies.keySet(), Set.of("__Host-access_token", "__Host-id_token", "__Host-refresh_token"));
      webTest.get("/protected/me").assertStatus(200);

      fixture.logout();
      assertTrue(webTest.cookies.cookies.isEmpty());
    }
  }

  @Test(dataProvider = "loginFailures")
  public void login_providerFailureThrows(String authorizePath, String tokenPath, String message) {
    // Use case: A provider that never issues an authorization code, or rejects or botches the token exchange, fails
    // the login with a message that says where the flow stopped, and the cookie jar stays empty.
    String callback = BASE_URL + "/oidc/return";
    try (var _ = new Web().get("/authorize/code", (_, res) -> redirect(res, callback + "?code=abc"))
                          .route(List.of("GET", "POST"), "/authorize/login-page", (_, res) -> redirect(res, "/login"))
                          .get("/authorize/no-code", (_, res) -> redirect(res, callback + "?error=access_denied"))
                          .get("/authorize/no-location", (_, res) -> redirect(res, "/hop"))
                          .get("/hop", (_, res) -> res.setStatus(302))
                          .get("/login", (_, res) -> res.setStatus(200))
                          .post("/token/no-access-token", (_, res) -> res.getWriter().write(NO_ACCESS_TOKEN_RESPONSE))
                          .post("/token/rejected", (_, res) -> {
                            res.setStatus(400);
                            res.getWriter().write(REJECTED_TOKEN_RESPONSE);
                          })
                          .start(PORT)) {
      // The local server stands in for the provider's authorize and token endpoints.
      var config = OIDCConfig.builder()
                             .authorizeEndpoint(URI.create(BASE_URL + authorizePath))
                             .tokenEndpoint(URI.create(BASE_URL + tokenPath))
                             .userinfoEndpoint(URI.create(BASE_URL + "/userinfo"))
                             .jwksEndpoint(URI.create(BASE_URL + "/jwks"))
                             .clientId("client")
                             .clientSecret("secret")
                             .build();
      var webTest = new WebTest(PORT);
      var fixture = new OIDCTestFixture(webTest, config);

      var e = expectThrows(IllegalStateException.class, () -> fixture.login(FusionAuthFixture.USER_EMAIL, FusionAuthFixture.DEFAULT_PASSWORD));
      assertEquals(e.getMessage(), message);
      assertTrue(webTest.cookies.cookies.isEmpty());
    }
  }

  @Test
  public void login_thenRequestProtectedRoute_succeeds() throws Exception {
    // Use case: After the fixture logs in, the same WebTest can call a route behind SSR authentication and gets 200
    // with the user's ID as the body.
    try (var web = new Web()) {
      // Serve the session endpoints and a protected route that returns the current user.
      web.install(sessionEndpoints);
      web.prefix("/protected", p -> {
        p.install(ssr.authenticated());
        p.get("/me", (_, res) -> {
          res.setStatus(200);
          res.getWriter().write(ssr.user());
        });
      });
      web.start(PORT);

      var webTest = new WebTest(PORT);
      var fixture = new OIDCTestFixture(webTest, oidcConfig);

      fixture.login(FusionAuthFixture.USER_EMAIL, FusionAuthFixture.DEFAULT_PASSWORD);

      // The cookies from the login authenticate the request to the protected route.
      webTest.get("/protected/me")
             .assertStatus(200)
             .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo(FusionAuthFixture.STANDARD_USER_ID));
    }
  }

  @Test
  public void logout_removesAuthCookies() throws Exception {
    // Use case: Logging out through the fixture after a login removes the access, ID and refresh token cookies.
    var webTest = new WebTest(PORT);
    var fixture = new OIDCTestFixture(webTest, oidcConfig);

    fixture.login(FusionAuthFixture.USER_EMAIL, FusionAuthFixture.DEFAULT_PASSWORD);
    fixture.logout();

    assertNull(webTest.cookies.get(ACCESS_COOKIE));
    assertNull(webTest.cookies.get(ID_COOKIE));
    assertNull(webTest.cookies.get(REFRESH_COOKIE));
  }
}
