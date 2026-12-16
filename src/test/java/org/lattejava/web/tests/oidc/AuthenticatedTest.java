/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.oidc;

import module java.base;
import module java.net.http;
import module org.lattejava.web;
import module org.testng;

import static org.lattejava.web.tests.oidc.FusionAuthFixture.*;
import static org.testng.Assert.*;

public class AuthenticatedTest extends BaseOIDCTest {
  @Test
  public void jwt_outsideProtectedRoute_throws() {
    // Use case: Reading the JWT when no authentication middleware has bound one throws UnauthenticatedException.
    expectThrows(UnauthenticatedException.class, OIDC::jwt);
  }

  @Test
  public void optionalJWT_outsideProtectedRoute_isEmpty() {
    // Use case: Reading the optional JWT when no authentication middleware has bound one returns empty.
    assertTrue(OIDC.optionalJWT().isEmpty());
  }

  @Test
  public void optionalUser_outsideProtectedRoute_isEmpty() {
    // Use case: Reading the optional user when no authentication middleware has bound a JWT returns empty.
    assertTrue(ssr.optionalUser().isEmpty());
  }

  @Test
  public void user_outsideProtectedRoute_throws() {
    // Use case: Reading the user when no authentication middleware has bound a JWT throws UnauthenticatedException.
    expectThrows(UnauthenticatedException.class, ssr::user);
  }

  @Test
  public void validAccessToken_callsHandler_withTranslatedUser() throws Exception {
    // Use case: A valid access token cookie reaches the handler, which can read the user translated from the JWT.
    String accessToken = FIXTURE.login(USER_EMAIL, DEFAULT_PASSWORD).accessToken();

    try (var web = new Web()) {
      web.install(sessionEndpoints);
      web.prefix("/protected", p -> {
        p.install(ssr.authenticated());
        p.get("/me", (_, res) -> {
          String subject = ssr.user();
          res.setStatus(200);
          res.getWriter().write(subject);
        });
      });
      web.start(PORT);

      HttpRequest req = HttpRequest.newBuilder(URI.create(BASE_URL + "/protected/me"))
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
}
