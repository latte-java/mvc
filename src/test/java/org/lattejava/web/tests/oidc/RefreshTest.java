/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.oidc;

import module java.base;
import module java.net.http;
import module org.lattejava.http;
import module org.lattejava.jwt;
import module org.lattejava.web;
import module org.testng;

import static org.lattejava.web.tests.oidc.FusionAuthFixture.*;
import static org.testng.Assert.*;

public class RefreshTest extends BaseOIDCTest {
  private static final int MOCK_PORT = 9099;

  private static FusionAuthFixture fastFixture;
  private static OIDC<JWT> fastOIDC;
  private static Middleware fastSessionEndpoints;
  private static FusionAuthFixture rotatingFixture;
  private static OIDC<JWT> rotatingOIDC;
  private static Middleware rotatingSessionEndpoints;

  @BeforeClass
  public static void setupOIDC() {
    var fastConfig = OIDCConfig.builder()
                               .issuer(STANDARD_ISSUER)
                               .clientId(FAST_APP_ID)
                               .clientSecret(FAST_APP_SECRET)
                               .build();
    fastOIDC = OIDC.ssr(fastConfig);
    fastSessionEndpoints = OIDC.sessionEndpoints(fastConfig);
    fastFixture = new FusionAuthFixture(new WebTest(PORT), fastConfig);

    var rotatingConfig = OIDCConfig.builder()
                                   .issuer(STANDARD_ISSUER)
                                   .clientId(ROTATING_APP_ID)
                                   .clientSecret(ROTATING_APP_SECRET)
                                   .build();
    rotatingOIDC = OIDC.ssr(rotatingConfig);
    rotatingSessionEndpoints = OIDC.sessionEndpoints(rotatingConfig);
    rotatingFixture = new FusionAuthFixture(new WebTest(PORT), rotatingConfig);
  }

  private static void assertLoginRedirect(HttpResponse<String> res) {
    assertEquals(res.statusCode(), 302);
    assertEquals(res.headers().firstValue("Location").orElse(null), "/login");
    Cookie returnTo = getCookie(res, "oidc_return_to");
    assertNotNull(returnTo, "Expected oidc_return_to cookie");
    assertEquals(returnTo.getValue(), "/protected/page");
  }

  @Test
  public void expiredAccessToken_validRefreshToken_refreshSucceeds_andSetsNewAccessTokenCookie() throws Exception {
    // Use case: An expired access token with a valid refresh token is refreshed, the page loads, and a new access token
    // cookie is set.
    Tokens tokens = fastFixture.login(USER_EMAIL, DEFAULT_PASSWORD);
    assertNotNull(tokens.refreshToken(), "fast app should issue a refresh token");
    // Wait for the short-lived access token to expire.
    Thread.sleep(2000);

    try (var web = new Web()) {
      web.install(fastSessionEndpoints);
      web.prefix("/protected", p -> {
        p.install(fastOIDC.authenticated());
        p.get("/page", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      HttpResponse<String> res = get("/protected/page", "access_token=" + tokens.accessToken() + "; refresh_token=" + tokens.refreshToken());
      assertEquals(res.statusCode(), 200);

      Cookie newAccess = getCookie(res, "access_token");
      assertNotNull(newAccess, "Expected refreshed access_token cookie");
      assertNotEquals(newAccess.getValue(), tokens.accessToken(), "Refreshed access token should differ from the original");
    }
  }

  @Test
  public void invalidAccessToken_invalidRefreshToken_clearsAuthCookies_redirectsToLogin() throws Exception {
    // Use case: Invalid access and refresh tokens redirect to the login page with the return-to URL saved and the token
    // cookies cleared.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.prefix("/protected", p -> {
        p.install(ssr.authenticated());
        p.get("/page", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      HttpResponse<String> res = get("/protected/page", "access_token=tampered; refresh_token=tampered");
      assertLoginRedirect(res);

      for (String name : List.of("access_token", "id_token", "refresh_token")) {
        Cookie c = getCookie(res, name);
        assertNotNull(c, "Expected cleared [" + name + "] cookie");
        assertEquals(c.getMaxAge(), Long.valueOf(0L));
      }
    }
  }

  @Test
  public void invalidAccessToken_noRefreshTokenCookie_clearsAuthCookies_redirectsToLogin() throws Exception {
    // Use case: An invalid access token with no refresh token on the same-site follow-up redirects to the login page,
    // saving the return-to URL without the guard parameter and clearing the token cookies.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.prefix("/protected", p -> {
        p.install(ssr.authenticated());
        p.get("/page", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      // The guard param stands in for the same-site follow-up that comes after the cross-site interstitial.
      HttpResponse<String> res = get("/protected/page?csroidcredirect=1", "access_token=tampered");
      assertLoginRedirect(res);

      for (String name : List.of("access_token", "id_token", "refresh_token")) {
        Cookie c = getCookie(res, name);
        assertNotNull(c, "Expected cleared [" + name + "] cookie");
        assertEquals(c.getMaxAge(), Long.valueOf(0L));
      }
    }
  }

  @Test
  public void rotationEnabled_refreshIssuesNewRefreshTokenCookie_withRefreshTokenMaxAge() throws Exception {
    // Use case: With refresh token rotation, a refresh sets a new HttpOnly refresh token cookie with the refresh token
    // lifetime.
    Tokens tokens = rotatingFixture.login(USER_EMAIL, DEFAULT_PASSWORD);
    assertNotNull(tokens.refreshToken());

    try (var web = new Web()) {
      web.install(rotatingSessionEndpoints);
      web.prefix("/protected", p -> {
        p.install(rotatingOIDC.authenticated());
        p.get("/page", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      HttpResponse<String> res = get("/protected/page", "access_token=tampered; refresh_token=" + tokens.refreshToken());
      assertEquals(res.statusCode(), 200);

      Cookie newRefresh = getCookie(res, "refresh_token");
      assertNotNull(newRefresh, "Expected refreshed refresh_token cookie");
      assertNotEquals(newRefresh.getValue(), tokens.refreshToken(), "OneTimeUse rotation should issue a different refresh token");
      assertEquals(newRefresh.getMaxAge(), Long.valueOf(Duration.ofDays(30).toSeconds()));
      assertTrue(newRefresh.isHttpOnly());
    }
  }

  @Test
  public void successfulRefresh_setsNewIdTokenCookie() throws Exception {
    // Use case: A successful refresh also sets a new ID token cookie that scripts can read.
    Tokens tokens = FIXTURE.login(USER_EMAIL, DEFAULT_PASSWORD);
    assertNotNull(tokens.idToken());

    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.prefix("/protected", p -> {
        p.install(ssr.authenticated());
        p.get("/page", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      HttpResponse<String> res = get("/protected/page", "access_token=tampered; refresh_token=" + tokens.refreshToken());
      assertEquals(res.statusCode(), 200);

      Cookie newId = getCookie(res, "id_token");
      assertNotNull(newId, "Expected refreshed id_token cookie");
      assertFalse(newId.isHttpOnly(), "id_token should not be HttpOnly");
    }
  }

  @Test
  public void tokenEndpointReturns5xx_returnsUnavailable_keepsAuthCookies() throws Exception {
    // Use case: A token endpoint server error during refresh returns the unavailable response and leaves the token
    // cookies alone, so the user is still signed in once the IdP recovers.
    try (MockIdP mock = new MockIdP(MOCK_PORT)) {
      OIDC<JWT> mockOIDC = OIDC.ssr(OIDCConfig.builder()
                                              .issuer(mock.issuer())
                                              .clientId("c")
                                              .clientSecret("s")
                                              .build());
      mock.onTokenEndpoint(500, """
          {"error":"server_error"}
          """);

      try (var web = new Web()) {
        web.prefix("/protected", p -> {
          p.install(mockOIDC.authenticated());
          p.get("/page", (_, res) -> res.setStatus(200));
        });
        web.start(PORT);

        HttpResponse<String> res = get("/protected/page", "access_token=tampered; refresh_token=any");
        assertEquals(res.statusCode(), 503);
        assertEquals(res.headers().allValues("Set-Cookie"), List.of());
      }
    }
  }

  @Test
  public void tokenEndpointUnreachable_returnsUnavailable_keepsAuthCookies() throws Exception {
    // Use case: A refresh that cannot connect to the token endpoint returns the unavailable response and leaves the
    // token cookies alone.
    OIDC<JWT> mockOIDC;
    try (MockIdP mock = new MockIdP(MOCK_PORT)) {
      mockOIDC = OIDC.ssr(OIDCConfig.builder()
                                    .issuer(mock.issuer())
                                    .clientId("c")
                                    .clientSecret("s")
                                    .build());
    }

    // The IdP is down from here on
    try (var web = new Web()) {
      web.prefix("/protected", p -> {
        p.install(mockOIDC.authenticated());
        p.get("/page", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      HttpResponse<String> res = get("/protected/page", "access_token=tampered; refresh_token=any");
      assertEquals(res.statusCode(), 503);
      assertEquals(res.headers().allValues("Set-Cookie"), List.of());
    }
  }

  @Test
  public void tokenEndpointReturns4xx_clearsAuthCookies_redirectsToLogin() throws Exception {
    // Use case: A token endpoint that rejects the refresh token redirects to the login page with the token cookies
    // cleared.
    try (MockIdP mock = new MockIdP(MOCK_PORT)) {
      OIDCConfig config = OIDCConfig.builder()
                                    .issuer(mock.issuer())
                                    .clientId("c")
                                    .clientSecret("s")
                                    .build();
      OIDC<JWT> mockOIDC = OIDC.ssr(config);
      mock.onTokenEndpoint(400, """
          {"error":"invalid_grant"}
          """);

      try (var web = new Web()) {
        web.install(OIDC.sessionEndpoints(config));
        web.prefix("/protected", p -> {
          p.install(mockOIDC.authenticated());
          p.get("/page", (_, res) -> res.setStatus(200));
        });
        web.start(PORT);

        HttpResponse<String> res = get("/protected/page", "access_token=tampered; refresh_token=any");
        assertLoginRedirect(res);

        for (String name : List.of("access_token", "id_token", "refresh_token")) {
          Cookie c = getCookie(res, name);
          assertNotNull(c, "Expected cleared [" + name + "] cookie");
          assertEquals(c.getMaxAge(), Long.valueOf(0L));
        }
      }
    }
  }

  @Test
  public void tokenEndpointStalls_requestEndsAfterTimeout_returnsUnavailable_keepsAuthCookies() throws Exception {
    // Use case: A token endpoint that accepts the connection and never answers does not hold the request open. The
    // refresh gives up, the request gets the unavailable response, and the token cookies are left alone.
    int stalledPort = 9098;
    try (ServerSocket _ = new ServerSocket(stalledPort); var web = new Web()) {
      OIDC<JWT> stalledOIDC = OIDC.ssr(OIDCConfig.builder()
                                                 .issuer(STANDARD_ISSUER)
                                                 .tokenEndpoint(URI.create("http://localhost:" + stalledPort + "/oauth2/token"))
                                                 .clientId(STANDARD_APP_ID)
                                                 .clientSecret(STANDARD_APP_SECRET)
                                                 .build());
      web.prefix("/protected", p -> {
        p.install(stalledOIDC.authenticated());
        p.get("/page", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      try (HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()) {
        HttpResponse<String> res = client.send(HttpRequest.newBuilder(URI.create(BASE_URL + "/protected/page"))
                                                          .header("Cookie", "access_token=tampered; refresh_token=any")
                                                          .timeout(Duration.ofSeconds(30))
                                                          .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(res.statusCode(), 503);
        assertEquals(res.headers().allValues("Set-Cookie"), List.of());
      }
    }
  }
}
