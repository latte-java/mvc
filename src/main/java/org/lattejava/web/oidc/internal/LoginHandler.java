/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.oidc.internal;

import module java.base;
import module org.lattejava.http;
import module org.lattejava.web;

/**
 * Redirects the browser to the IdP's authorization endpoint with PKCE. The random state value doubles as the PKCE code
 * verifier and is stored in a transient cookie, as is any safe {@code return_to} path.
 *
 * @author Brian Pontarelli
 */
public class LoginHandler implements Handler {
  private static final SecureRandom RANDOM = new SecureRandom();

  private final BrowserSettings browser;
  private final OIDCConfig config;

  public LoginHandler(OIDCConfig config, BrowserSettings browser) {
    this.config = config;
    this.browser = browser;
  }

  @Override
  public void handle(HTTPRequest req, HTTPResponse res) throws Exception {
    // The state travels in URLs. The PKCE verifier must not, so it is a separate value kept only in the cookie.
    String state = randomHex(16);
    String codeVerifier = randomHex(32); // 64 hex chars; PKCE requires 43 to 128
    String codeChallenge = Tools.computeCodeChallenge(codeVerifier);

    Tools.addTransientCookie(req, res, browser.stateCookieName(), state + "." + codeVerifier);

    String returnTo = req.getURLParameter("return_to");
    if (isSafeReturnTo(returnTo)) {
      Tools.addTransientCookie(req, res, browser.returnToCookieName(), returnTo);
    }

    URI redirectURI = URI.create(req.getBaseURL() + browser.callbackPath());
    StringBuilder url = new StringBuilder(config.authorizeEndpoint().toString());
    url.append(url.indexOf("?") < 0 ? '?' : '&');
    url.append("response_type=code");
    url.append("&client_id=").append(URLEncoder.encode(config.clientId(), StandardCharsets.UTF_8));
    url.append("&redirect_uri=").append(URLEncoder.encode(redirectURI.toString(), StandardCharsets.UTF_8));
    url.append("&scope=").append(URLEncoder.encode(String.join(" ", config.scopes()), StandardCharsets.UTF_8));
    url.append("&state=").append(state);
    url.append("&code_challenge=").append(codeChallenge);
    url.append("&code_challenge_method=S256");

    String idpHint = req.getURLParameter("idp_hint");
    if (idpHint != null && !idpHint.isBlank()) {
      url.append("&idp_hint=").append(URLEncoder.encode(idpHint, StandardCharsets.UTF_8));
    }

    res.sendRedirect(url.toString());
  }

  private static String randomHex(int bytes) {
    byte[] buffer = new byte[bytes];
    RANDOM.nextBytes(buffer);
    return HexFormat.of().formatHex(buffer);
  }

  private static boolean isSafeReturnTo(String value) {
    if (value == null || value.isBlank()) {
      return false;
    }

    if (!value.startsWith("/")) {
      return false;
    }

    return !value.startsWith("//") && !value.startsWith("/\\");
  }
}
