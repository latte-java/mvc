/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.oidc.internal;

import module org.lattejava.http;
import module org.lattejava.web;

/**
 * HTML/redirect challenge for the SSR profile. On an authentication failure it clears credentials, records the
 * request's path and query string as the return-to value, and redirects to the login path. Authorization failure and
 * IdP-unavailable delegate to the configured {@link BrowserSettings#forbiddenHandler()} /
 * {@link BrowserSettings#unavailableHandler()}.
 *
 * @author Brian Pontarelli
 */
public class RedirectChallenge implements AuthChallenge {
  private final BrowserSettings settings;

  public RedirectChallenge(BrowserSettings settings) {
    this.settings = settings;
  }

  @Override
  public void forbidden(HTTPRequest req, HTTPResponse res) throws Exception {
    settings.forbiddenHandler().handle(req, res);
  }

  @Override
  public void unauthenticated(HTTPRequest req, HTTPResponse res, TokenWriter writer) throws Exception {
    writer.clear(req, res);
    String query = req.getQueryString();
    String returnTo = query == null || query.isEmpty() ? req.getPath() : req.getPath() + "?" + query;
    if (Tools.isSafeReturnTo(returnTo)) {
      Tools.addTransientCookie(req, res, settings.returnToCookieName(), returnTo);
    }

    res.sendRedirect(settings.loginPath());
  }

  @Override
  public void unavailable(HTTPRequest req, HTTPResponse res) throws Exception {
    settings.unavailableHandler().handle(req, res);
  }
}
