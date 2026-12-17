/*
 * Copyright (c) 2026 The Latte Project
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

/**
 * Tests that each {@link BrowserSettings} path, cookie name, redirect target and handler set off its default reaches the
 * session endpoints and the redirect challenge that read it.
 */
public class BrowserSettingsEndToEndTest extends BaseOIDCTest {
  private static final String TOKEN_RESPONSE = """
      {
        "access_token": "{{accessToken}}",
        "id_token": "{{idToken}}",
        "expires_in": 3600
      }""";

  @DataProvider
  public static Object[][] errorPages() {
    return new Object[][]{
        {"/oops", "/oops?oidc_error=invalid_state&oidc_error_description=Invalid+state"},
        {"/oops?from=login", "/oops?from=login&oidc_error=invalid_state&oidc_error_description=Invalid+state"}
    };
  }

  private static void assertCleared(HttpResponse<String> res, String... names) {
    for (String name : names) {
      Cookie c = getCookie(res, name);
      assertNotNull(c, "Expected cleared [" + name + "] cookie");
      assertEquals(c.getMaxAge(), Long.valueOf(0L), "Expected Max-Age=0 for [" + name + "]");
    }
  }

  private static String cookieValue(HttpResponse<String> res, String name) {
    Cookie c = getCookie(res, name);
    assertNotNull(c, "Expected [" + name + "] cookie");
    return c.getValue();
  }

  private static BrowserSettings.Builder customSettings() {
    return BrowserSettings.builder()
                          .loginPath("/auth/start")
                          .callbackPath("/auth/callback")
                          .logoutPath("/auth/end")
                          .logoutReturnPath("/auth/ended")
                          .stateCookieName("app_state")
                          .returnToCookieName("app_return_to")
                          .postLoginPage("/home")
                          .postLogoutPage("/goodbye")
                          .errorPage("/oops");
  }

  @Test(dataProvider = "errorPages")
  public void callbackError_redirectsToCustomErrorPage(String errorPage, String location) throws Exception {
    // Use case: A failed callback redirects to the custom error page, adding the error to its query string if it has
    // one, and clears the state and return-to cookies by their custom names. A state cookie with the default name
    // isn't read.
    try (var web = new Web()) {
      web.install(OIDC.sessionEndpoints(configFor(STANDARD_APP_ID), customSettings().errorPage(errorPage).build()));
      web.start(PORT);

      HttpResponse<String> res = get("/auth/callback?code=the-code&state=the-state", "oidc_state=the-state");
      assertEquals(res.statusCode(), 302);
      assertEquals(res.headers().firstValue("Location").orElse(null), location);
      assertCleared(res, "app_state", "app_return_to");
      assertNull(getCookie(res, "oidc_state"), "The default state cookie name should not be used");
    }
  }

  @Test
  public void callback_customPathsCookieNamesAndPostLoginPage() throws Exception {
    // Use case: The callback is served at the custom callback path and sends it as the redirect URI of the code
    // exchange, reads the state and return-to cookies by their custom names, clears them, and redirects to the
    // return-to path, or to the custom post-login page when there is none.
    Tokens tokens = FIXTURE.login(USER_EMAIL, DEFAULT_PASSWORD);
    AtomicReference<Map<String, List<String>>> exchange = new AtomicReference<>();

    try (var web = new Web()) {
      // The app's own server plays the token endpoint, so the exchange it receives can be checked.
      web.post("/idp/token", (req, res) -> {
        exchange.set(req.getFormData());
        res.setStatus(200);
        res.setContentType("application/json");
        res.getWriter().write(TOKEN_RESPONSE.replace("{{accessToken}}", tokens.accessToken())
                                            .replace("{{idToken}}", tokens.idToken()));
      });
      web.install(OIDC.sessionEndpoints(OIDCConfig.builder()
                                                  .issuer(STANDARD_ISSUER)
                                                  .clientId(STANDARD_APP_ID)
                                                  .clientSecret(STANDARD_APP_SECRET)
                                                  .tokenEndpoint(URI.create(BASE_URL + "/idp/token"))
                                                  .build(),
          customSettings().build()));
      web.start(PORT);

      // A callback with a return-to cookie redirects there.
      HttpResponse<String> res = get("/auth/callback?code=the-code&state=the-state",
          "app_state=the-state.the-verifier; app_return_to=/reports");
      assertEquals(res.statusCode(), 302);
      assertEquals(res.headers().firstValue("Location").orElse(null), "/reports");
      assertEquals(exchange.get().get("redirect_uri"), List.of(BASE_URL + "/auth/callback"));
      assertEquals(exchange.get().get("code_verifier"), List.of("the-verifier"));
      assertCleared(res, "app_state", "app_return_to");
      assertNotNull(getCookie(res, "access_token"), "Expected access_token cookie");

      // A callback without one redirects to the post-login page.
      res = get("/auth/callback?code=the-code&state=the-state", "app_state=the-state.the-verifier");
      assertEquals(res.statusCode(), 302);
      assertEquals(res.headers().firstValue("Location").orElse(null), "/home");

      // The default callback path is not served.
      assertEquals(get("/oidc/return?code=the-code&state=the-state", "app_state=the-state.the-verifier").statusCode(), 404);
    }
  }

  @Test
  public void challenge_redirectsToCustomLoginPath() throws Exception {
    // Use case: An unauthenticated request to a protected page redirects to the custom login path and saves where it
    // was going in the return-to cookie with the custom name.
    OIDC<String> customSSR = OIDC.ssr(configFor(STANDARD_APP_ID), customSettings().build(), JWT::subject);
    try (var web = new Web()) {
      web.prefix("/protected", p -> {
        p.install(customSSR.authenticated());
        p.get("/page", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      HttpResponse<String> res = get("/protected/page?tab=billing", null);
      assertEquals(res.statusCode(), 302);
      assertEquals(res.headers().firstValue("Location").orElse(null), "/auth/start");
      assertEquals(cookieValue(res, "app_return_to"), "/protected/page?tab=billing");
      assertNull(getCookie(res, "oidc_return_to"), "The default return-to cookie name should not be used");
    }
  }

  @Test
  public void login_customPathsAndCookieNames() throws Exception {
    // Use case: The login is served at the custom login path, sends the custom callback path as the redirect URI and
    // writes the state and return-to cookies under their custom names. The default login path is not served.
    try (var web = new Web()) {
      web.install(OIDC.sessionEndpoints(configFor(STANDARD_APP_ID), customSettings().build()));
      web.start(PORT);

      HttpResponse<String> res = get("/auth/start?return_to=/reports", null);
      assertEquals(res.statusCode(), 302);
      URI authorize = URI.create(res.headers().firstValue("Location").orElseThrow());
      assertEquals(authorize.getScheme() + "://" + authorize.getAuthority() + authorize.getPath(), FA_BASE_URL + "/oauth2/authorize/" + STANDARD_TENANT_ID);
      Map<String, String> params = parseQuery(authorize.getRawQuery());
      assertEquals(params.get("redirect_uri"), BASE_URL + "/auth/callback");

      // The state cookie holds the state sent to the IdP, and the return-to cookie holds the requested path.
      assertTrue(cookieValue(res, "app_state").startsWith(params.get("state") + "."));
      assertEquals(cookieValue(res, "app_return_to"), "/reports");
      assertNull(getCookie(res, "oidc_state"), "The default state cookie name should not be used");
      assertNull(getCookie(res, "oidc_return_to"), "The default return-to cookie name should not be used");

      assertEquals(get("/login", null).statusCode(), 404);
    }
  }

  @Test
  public void logout_customPathsAndPostLogoutPage() throws Exception {
    // Use case: Logout is served at the custom logout path and sends the custom logout return path to the IdP, which
    // in turn clears the cookies by their custom names and redirects to the custom post-logout page. The default paths
    // are not served.
    try (var web = new Web()) {
      web.install(OIDC.sessionEndpoints(configFor(STANDARD_APP_ID), customSettings().build()));
      web.start(PORT);

      // The logout path redirects to the IdP with the custom return path.
      HttpResponse<String> res = get("/auth/end", "id_token=opaque-id-token");
      assertEquals(res.statusCode(), 302);
      URI logout = URI.create(res.headers().firstValue("Location").orElseThrow());
      assertEquals(parseQuery(logout.getRawQuery()).get("post_logout_redirect_uri"), BASE_URL + "/auth/ended");

      // The return path clears the cookies and redirects to the post-logout page.
      res = get("/auth/ended", "app_state=s; app_return_to=/reports");
      assertEquals(res.statusCode(), 302);
      assertEquals(res.headers().firstValue("Location").orElse(null), "/goodbye");
      assertCleared(res, "access_token", "id_token", "refresh_token", "app_state", "app_return_to");

      assertEquals(get("/logout", null).statusCode(), 404);
      assertEquals(get("/oidc/logout-return", null).statusCode(), 404);
    }
  }

  @Test
  public void logoutWithoutIdPLogout_redirectsToCustomPostLogoutPage() throws Exception {
    // Use case: With no IdP logout endpoint, the custom logout path clears the cookies by their custom names and
    // redirects to the custom post-logout page.
    var noLogoutConfig = OIDCConfig.builder()
                                   .authorizeEndpoint(URI.create(FA_BASE_URL + "/oauth2/authorize"))
                                   .tokenEndpoint(URI.create(FA_BASE_URL + "/oauth2/token"))
                                   .userinfoEndpoint(URI.create(FA_BASE_URL + "/oauth2/userinfo"))
                                   .jwksEndpoint(URI.create(FA_BASE_URL + "/.well-known/jwks.json"))
                                   .clientId(STANDARD_APP_ID)
                                   .clientSecret(STANDARD_APP_SECRET)
                                   .build();
    try (var web = new Web()) {
      web.install(OIDC.sessionEndpoints(noLogoutConfig, customSettings().build()));
      web.start(PORT);

      HttpResponse<String> res = get("/auth/end", "app_state=s; app_return_to=/reports");
      assertEquals(res.statusCode(), 302);
      assertEquals(res.headers().firstValue("Location").orElse(null), "/goodbye");
      assertCleared(res, "access_token", "id_token", "refresh_token", "app_state", "app_return_to");
    }
  }

  @Test
  public void unavailable_usesCustomHandler() throws Exception {
    // Use case: When a refresh can't reach the IdP, the custom unavailable handler writes the response.
    int closedPort;
    try (var socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }

    var settings = customSettings().unavailableHandler((_, res) -> {
                                     res.setStatus(503);
                                     res.setContentType("text/plain");
                                     res.getWriter().write("custom unavailable");
                                   })
                                   .build();
    OIDC<String> customSSR = OIDC.ssr(OIDCConfig.builder()
                                                .issuer(STANDARD_ISSUER)
                                                .clientId(STANDARD_APP_ID)
                                                .clientSecret(STANDARD_APP_SECRET)
                                                .tokenEndpoint(URI.create("http://localhost:" + closedPort + "/oauth2/token"))
                                                .build(),
        settings,
        JWT::subject);

    try (var web = new Web()) {
      web.prefix("/protected", p -> {
        p.install(customSSR.authenticated());
        p.get("/page", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      HttpResponse<String> res = get("/protected/page", "access_token=tampered; refresh_token=any");
      assertEquals(res.statusCode(), 503);
      assertEquals(res.body(), "custom unavailable");
    }
  }
}
