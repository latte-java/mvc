/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.oidc;

import module java.base;
import module org.lattejava.http;

import org.lattejava.web.*;
import org.lattejava.web.oidc.internal.*;

/**
 * Per-browser-profile settings: the session-flow paths, cookie names, redirect targets, and challenge handlers, plus
 * the token transport. Token transport is entirely the concern of the {@link TokenReader} and {@link TokenWriter},
 * which default to cookies. All fields have sensible defaults; override via {@link #builder()}.
 *
 * @author Brian Pontarelli
 */
public record BrowserSettings(
    TokenReader tokenReader,
    TokenWriter tokenWriter,
    String stateCookieName,
    String returnToCookieName,
    String loginPath,
    String callbackPath,
    String logoutPath,
    String logoutReturnPath,
    String postLoginPage,
    String postLogoutPage,
    String errorPage,
    Handler forbiddenHandler,
    Handler unavailableHandler
) {
  /**
   * @return A new Builder pre-populated with sensible defaults.
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * A builder for {@link BrowserSettings}. The token transport defaults to a {@link CookieTokenReader} /
   * {@link CookieTokenWriter} pair using the token cookie names ({@code access_token}, {@code refresh_token},
   * {@code id_token} unless set) and a 30-day refresh-cookie max age. To replace the transport entirely, supply a
   * {@link #tokenReader(TokenReader)} / {@link #tokenWriter(TokenWriter)}; the token cookie names are then unused.
   * <p>
   * Any of the cookie names may carry the {@code __Host-} prefix, so that no other host on the domain can set or
   * shadow them. The cookie writer adds the attributes the prefix requires.
   * <p>
   * The id token cookie is readable by scripts, so its name can't carry the {@code __Http-} or {@code __Host-Http-}
   * prefix, which require {@code HttpOnly}. {@link #build()} throws {@link IllegalStateException} for such a name. The
   * access and refresh token cookies are {@code HttpOnly} and may use any prefix.
   */
  public static class Builder {
    private String accessTokenCookieName = CookieTokenWriter.ACCESS_TOKEN_COOKIE;
    private String callbackPath = "/oidc/return";
    private String errorPage = "/";
    private Handler forbiddenHandler = Defaults::forbidden;
    private String idTokenCookieName = CookieTokenWriter.ID_TOKEN_COOKIE;
    private String loginPath = "/login";
    private String logoutPath = "/logout";
    private String logoutReturnPath = "/oidc/logout-return";
    private String postLoginPage = "/";
    private String postLogoutPage = "/";
    private String refreshTokenCookieName = CookieTokenWriter.REFRESH_TOKEN_COOKIE;
    private String returnToCookieName = "oidc_return_to";
    private String stateCookieName = "oidc_state";
    private TokenReader tokenReader;
    private TokenWriter tokenWriter;
    private Handler unavailableHandler = Defaults::unavailable;

    /**
     * Returns a new {@link BrowserSettings}, using the default cookie transport for any reader or writer that was not
     * set.
     *
     * @return The settings.
     */
    public BrowserSettings build() {
      // The default writer makes the id token cookie readable by scripts, which the Http prefixes forbid. Failing here
      // beats failing in the callback, after the user has logged in.
      if (tokenWriter == null &&
          (idTokenCookieName.regionMatches(true, 0, "__Http-", 0, 7) || idTokenCookieName.regionMatches(true, 0, "__Host-Http-", 0, 12))) {
        throw new IllegalStateException("The id token cookie [" + idTokenCookieName + "] has a prefix that requires HttpOnly, but the id token cookie is readable by scripts. Use the [__Host-] or [__Secure-] prefix instead");
      }

      TokenReader reader = tokenReader != null
          ? tokenReader
          : new CookieTokenReader(accessTokenCookieName, refreshTokenCookieName, idTokenCookieName);
      TokenWriter writer = tokenWriter != null
          ? tokenWriter
          : new CookieTokenWriter(accessTokenCookieName, refreshTokenCookieName, idTokenCookieName,
              CookieTokenWriter.REFRESH_TOKEN_MAX_AGE);
      return new BrowserSettings(reader, writer, stateCookieName, returnToCookieName, loginPath, callbackPath,
          logoutPath, logoutReturnPath, postLoginPage, postLogoutPage, errorPage, forbiddenHandler, unavailableHandler);
    }

    public Builder accessTokenCookieName(String value) {
      this.accessTokenCookieName = Objects.requireNonNull(value, "accessTokenCookieName must not be null");
      return this;
    }

    public Builder callbackPath(String value) {
      this.callbackPath = value;
      return this;
    }

    public Builder errorPage(String value) {
      this.errorPage = value;
      return this;
    }

    public Builder forbiddenHandler(Handler value) {
      this.forbiddenHandler = value;
      return this;
    }

    public Builder idTokenCookieName(String value) {
      this.idTokenCookieName = Objects.requireNonNull(value, "idTokenCookieName must not be null");
      return this;
    }

    public Builder loginPath(String value) {
      this.loginPath = value;
      return this;
    }

    public Builder logoutPath(String value) {
      this.logoutPath = value;
      return this;
    }

    public Builder logoutReturnPath(String value) {
      this.logoutReturnPath = value;
      return this;
    }

    public Builder postLoginPage(String value) {
      this.postLoginPage = value;
      return this;
    }

    public Builder postLogoutPage(String value) {
      this.postLogoutPage = value;
      return this;
    }

    public Builder refreshTokenCookieName(String value) {
      this.refreshTokenCookieName = Objects.requireNonNull(value, "refreshTokenCookieName must not be null");
      return this;
    }

    public Builder returnToCookieName(String value) {
      this.returnToCookieName = value;
      return this;
    }

    public Builder stateCookieName(String value) {
      this.stateCookieName = value;
      return this;
    }

    public Builder tokenReader(TokenReader value) {
      this.tokenReader = value;
      return this;
    }

    public Builder tokenWriter(TokenWriter value) {
      this.tokenWriter = value;
      return this;
    }

    public Builder unavailableHandler(Handler value) {
      this.unavailableHandler = value;
      return this;
    }
  }

  /**
   * Minimal default page handlers for the redirect challenge.
   */
  static final class Defaults {
    private Defaults() {
    }

    static void forbidden(HTTPRequest req, HTTPResponse res) throws Exception {
      res.setStatus(403);
      res.setContentType("text/html; charset=utf-8");
      res.getWriter().write("<!DOCTYPE html><html lang=\"en\"><head><title>Forbidden</title></head>"
          + "<body><h1>403 Forbidden</h1></body></html>");
    }

    static void unavailable(HTTPRequest req, HTTPResponse res) throws Exception {
      res.setStatus(503);
      res.setContentType("text/html; charset=utf-8");
      res.getWriter().write(
          "<!DOCTYPE html><html lang=\"en\"><head><title>Service Unavailable</title></head>"
              + "<body><h1>503 Service Unavailable</h1></body></html>");
    }
  }
}
