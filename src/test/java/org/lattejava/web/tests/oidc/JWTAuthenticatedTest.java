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

public class JWTAuthenticatedTest extends BaseOIDCTest {
  @DataProvider
  public static Object[][] forgedAccessTokens() {
    return new Object[][]{
        {"payload altered after signing", (UnaryOperator<String>) ForgedTokens::alterSubject},
        {"signed by a foreign key", (UnaryOperator<String>) ForgedTokens::signWithForeignKey},
        {"unsigned", (UnaryOperator<String>) ForgedTokens::unsigned}
    };
  }

  @Test(dataProvider = "forgedAccessTokens")
  public void forgedAccessToken_returns401(String forgery, UnaryOperator<String> forge) throws Exception {
    // Use case: An access token whose signature doesn't verify against the issuer's keys returns 401 and the handler
    // never runs, while the same token as issued reaches the handler.
    Tokens tokens = FIXTURE.login(USER_EMAIL, DEFAULT_PASSWORD);
    AtomicBoolean handled = new AtomicBoolean();

    try (var web = new Web()) {
      web.get("/api/me", (_, res) -> {
        handled.set(true);
        res.setStatus(200);
      }, spa.authenticated());
      web.start(PORT);

      // The token as issued reaches the handler.
      assertEquals(get("/api/me", "access_token=" + tokens.accessToken()).statusCode(), 200);
      assertTrue(handled.getAndSet(false));

      // The forged token is rejected before the handler.
      assertEquals(get("/api/me", "access_token=" + forge.apply(tokens.accessToken())).statusCode(), 401, forgery);
      assertFalse(handled.get(), forgery);
    }
  }

  @Test
  public void accessTokenValidator_readsHeader_andRejectsWhenItThrows() throws Exception {
    // Use case: An access token validator can decide from the token's header, and a validator that throws rejects the
    // token with a 401.
    Tokens tokens = FIXTURE.login(USER_EMAIL, DEFAULT_PASSWORD);
    var builder = OIDCConfig.builder().issuer(STANDARD_ISSUER).clientId(STANDARD_APP_ID).clientSecret(STANDARD_APP_SECRET);
    OIDC<String> byHeader = OIDC.spa(builder.accessTokenValidator(jwt -> jwt.header().kid() != null).build(), JWT::subject);
    OIDC<String> wrongHeader = OIDC.spa(builder.accessTokenValidator(jwt -> "no-such-key".equals(jwt.header().kid())).build(), JWT::subject);
    OIDC<String> throwing = OIDC.spa(builder.accessTokenValidator(jwt -> jwt.getString("missing").isEmpty()).build(), JWT::subject);

    try (var web = new Web()) {
      web.get("/api/header", (_, res) -> res.setStatus(200), byHeader.authenticated());
      web.get("/api/wrong", (_, res) -> res.setStatus(200), wrongHeader.authenticated());
      web.get("/api/throws", (_, res) -> res.setStatus(200), throwing.authenticated());
      web.start(PORT);

      assertEquals(get("/api/header", "access_token=" + tokens.accessToken()).statusCode(), 200);
      assertEquals(get("/api/wrong", "access_token=" + tokens.accessToken()).statusCode(), 401);
      assertEquals(get("/api/throws", "access_token=" + tokens.accessToken()).statusCode(), 401);
    }
  }

  @Test
  public void accessTokenValidator_rejectsIDTokenUsedAsAccessToken() throws Exception {
    // Use case: With an access token validator configured, an id token presented as the access token returns 401, in a
    // cookie or as a bearer token, and a real access token still reaches the handler.
    var config = OIDCConfig.builder()
                           .issuer(STANDARD_ISSUER)
                           .clientId(STANDARD_APP_ID)
                           .clientSecret(STANDARD_APP_SECRET)
                           .accessTokenValidator(jwt -> "at".equals(jwt.getString("tty")))
                           .build();
    OIDC<String> typedSPA = OIDC.spa(config, JWT::subject);
    OIDC<String> typedAPI = OIDC.api(config, JWT::subject);
    Tokens tokens = FIXTURE.login(USER_EMAIL, DEFAULT_PASSWORD);

    try (var web = new Web()) {
      web.get("/api/me", (_, res) -> res.setStatus(200), typedSPA.authenticated());
      web.get("/api/bearer", (_, res) -> res.setStatus(200), typedAPI.authenticated());
      web.start(PORT);

      assertEquals(get("/api/me", "access_token=" + tokens.accessToken()).statusCode(), 200);
      assertEquals(get("/api/me", "access_token=" + tokens.idToken()).statusCode(), 401);

      try (var client = HttpClient.newHttpClient()) {
        for (var entry : Map.of(tokens.accessToken(), 200, tokens.idToken(), 401).entrySet()) {
          HttpRequest req = HttpRequest.newBuilder(URI.create(BASE_URL + "/api/bearer"))
                                       .header("Authorization", "Bearer " + entry.getKey())
                                       .build();
          assertEquals(client.send(req, HttpResponse.BodyHandlers.discarding()).statusCode(), (int) entry.getValue());
        }
      }
    }
  }

  @Test
  public void invalidAccessToken_invalidRefreshToken_clearsAuthCookies_returns401() throws Exception {
    // Use case: A SPA request with invalid access and refresh tokens returns 401 without a redirect and clears the
    // token cookies.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.prefix("/api", p -> {
        p.install(spa.authenticated());
        p.get("/me", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      HttpResponse<String> res = get("/api/me", "access_token=tampered; refresh_token=tampered");
      assertEquals(res.statusCode(), 401);
      assertNull(res.headers().firstValue("Location").orElse(null));
      assertNull(getCookie(res, "oidc_return_to"), "401 path should not set the return-to cookie");

      for (String name : List.of("access_token", "id_token", "refresh_token")) {
        Cookie c = getCookie(res, name);
        assertNotNull(c, "Expected cleared [" + name + "] cookie");
        assertEquals(c.getMaxAge(), Long.valueOf(0L));
      }
    }
  }

  @Test
  public void noAccessTokenCookie_returns401() throws Exception {
    // Use case: A SPA request with no cookies returns 401 without a redirect or a return-to cookie.
    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.prefix("/api", p -> {
        p.install(spa.authenticated());
        p.get("/me", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      HttpResponse<String> res = get("/api/me", null);
      assertEquals(res.statusCode(), 401);
      assertNull(res.headers().firstValue("Location").orElse(null));
      assertNull(getCookie(res, "oidc_return_to"), "401 path should not set the return-to cookie");
    }
  }

  @Test
  public void validAccessToken_callsHandler_withTranslatedUser() throws Exception {
    // Use case: A valid access token cookie reaches the handler, which can read the user translated from the JWT.
    String accessToken = FIXTURE.login(USER_EMAIL, DEFAULT_PASSWORD).accessToken();

    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.prefix("/api", p -> {
        p.install(spa.authenticated());
        p.get("/me", (_, res) -> {
          String subject = spa.user();
          res.setStatus(200);
          res.getWriter().write(subject);
        });
      });
      web.start(PORT);

      HttpRequest req = HttpRequest.newBuilder(URI.create(BASE_URL + "/api/me"))
                                   .header("Cookie", "access_token=" + accessToken)
                                   .GET()
                                   .build();
      try (var client = HttpClient.newHttpClient()) {
        HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());

        assertEquals(res.statusCode(), 200);
        assertEquals(res.body(), STANDARD_USER_ID);
      }
    }
  }

  @Test
  public void validRefreshToken_refreshSucceeds_callsHandler() throws Exception {
    // Use case: An invalid access token with a valid refresh token is refreshed, the handler runs, and a new access
    // token cookie is set.
    Tokens tokens = FIXTURE.login(USER_EMAIL, DEFAULT_PASSWORD);
    assertNotNull(tokens.refreshToken());

    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.prefix("/api", p -> {
        p.install(spa.authenticated());
        p.get("/me", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      HttpResponse<String> res = get("/api/me", "access_token=tampered; refresh_token=" + tokens.refreshToken());
      assertEquals(res.statusCode(), 200);

      Cookie newAccess = getCookie(res, "access_token");
      assertNotNull(newAccess, "Expected refreshed access_token cookie");
      assertNotEquals(newAccess.getValue(), "tampered");
    }
  }
}
