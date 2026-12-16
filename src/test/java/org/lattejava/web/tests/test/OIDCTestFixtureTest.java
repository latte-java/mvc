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
  private static final String REFRESH_COOKIE = "refresh_token";

  private static OIDC<String> ssr;
  private static Middleware sessionEndpoints;
  private static OIDCConfig oidcConfig;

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
