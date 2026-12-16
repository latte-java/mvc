/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.oidc;

import module java.base;
import module org.lattejava.http;
import module org.lattejava.web;

import org.testng.annotations.*;

import static org.testng.Assert.*;

/**
 * Verifies the settings pattern: {@link APISettings} and {@link BrowserSettings} carry only a {@link TokenReader} and
 * {@link TokenWriter} (plus, for the browser, session config). The settings do not model cookie or header details
 * themselves — those live entirely on the reader/writer. Defaults resolve to the mode's standard transport; a supplied
 * reader/writer supersedes the default regardless of what mechanism it uses.
 *
 * @author Brian Pontarelli
 */
public class SettingsTest {
  private static final TokenWriter NO_OP_WRITER = new TokenWriter() {
    @Override
    public void clear(HTTPRequest req, HTTPResponse res) {
    }

    @Override
    public void write(HTTPRequest req, HTTPResponse res, Tokens tokens) {
    }
  };

  @Test
  public void apiSettings_customSupersedesDefaults() {
    // Use case: API settings built with a custom token reader and writer use them in place of the defaults.
    TokenReader reader = req -> new Tokens(null, null, null, null);
    APISettings settings = APISettings.builder().tokenReader(reader).tokenWriter(NO_OP_WRITER).build();
    assertSame(settings.tokenReader(), reader);
    assertSame(settings.tokenWriter(), NO_OP_WRITER);
  }

  @Test
  public void apiSettings_defaultsToHeaderTransport() {
    // Use case: Default API settings read and write tokens through request and response headers and never set cookies.
    APISettings settings = APISettings.builder().build();

    // The default reader takes the access and refresh tokens from request headers.
    var req = new HTTPRequest();
    req.addHeader("Authorization", "Bearer ACCESS");
    req.addHeader("X-Refresh-Token", "REFRESH");
    Tokens read = settings.tokenReader().read(req);
    assertEquals(read.accessToken(), "ACCESS");
    assertEquals(read.refreshToken(), "REFRESH");

    // The default writer puts the tokens in response headers and sets no cookies.
    var res = new HTTPResponse();
    settings.tokenWriter().write(req, res, new Tokens("NEW_ACCESS", "NEW_REFRESH", null, null));
    assertEquals(res.getHeader("X-Access-Token"), "NEW_ACCESS");
    assertEquals(res.getHeader("X-Refresh-Token"), "NEW_REFRESH");
    assertTrue(res.getCookies().isEmpty());
  }

  @Test
  public void browserSettings_customSupersedesDefaults() {
    // Use case: Browser settings built with a custom token reader and writer use them in place of the defaults,
    // whatever transport they use.
    TokenReader reader = req -> new Tokens(null, null, null, null);
    BrowserSettings settings = BrowserSettings.builder().tokenReader(reader).tokenWriter(NO_OP_WRITER).build();
    assertSame(settings.tokenReader(), reader);
    assertSame(settings.tokenWriter(), NO_OP_WRITER);
  }

  @Test
  public void browserSettings_customTokenCookieNames() {
    // Use case: An app renames its token cookies to __Host- names on the builder. The default reader reads only those
    // names, ignoring a cookie with a default name, and the default writer writes them with the attributes the prefix
    // requires.
    BrowserSettings settings = BrowserSettings.builder()
                                              .accessTokenCookieName("__Host-access_token")
                                              .idTokenCookieName("__Host-id_token")
                                              .refreshTokenCookieName("__Host-refresh_token")
                                              .build();

    // The default reader and writer use the configured names.
    var req = new HTTPRequest();
    req.addCookies(new Cookie("__Host-access_token", "ACCESS"), new Cookie("__Host-refresh_token", "REFRESH"),
        new Cookie("__Host-id_token", "ID"), new Cookie("access_token", "WRONG"));
    Tokens read = settings.tokenReader().read(req);
    assertEquals(read.accessToken(), "ACCESS");
    assertEquals(read.refreshToken(), "REFRESH");
    assertEquals(read.idToken(), "ID");

    var res = new HTTPResponse();
    settings.tokenWriter().write(req, res, new Tokens("NEW_ACCESS", "NEW_REFRESH", "NEW_ID", null));
    Map<String, Cookie> written = new HashMap<>();
    res.getCookies().forEach(c -> written.put(c.name, c));
    assertEquals(written.keySet(), Set.of("__Host-access_token", "__Host-id_token", "__Host-refresh_token"));
    written.values().forEach(c -> {
      assertTrue(c.secure, c.name);
      assertEquals(c.path, "/", c.name);
      assertNull(c.domain, c.name);
    });
  }

  @Test
  public void browserSettings_customTransportIgnoresIdTokenCookieName() {
    // Use case: An app supplies its own token writer, so the token cookie names are unused and an Http prefix on the
    // id token name is not an error.
    BrowserSettings settings = BrowserSettings.builder()
                                              .idTokenCookieName("__Host-Http-id_token")
                                              .tokenWriter(NO_OP_WRITER)
                                              .build();
    assertSame(settings.tokenWriter(), NO_OP_WRITER);
  }

  @Test
  public void browserSettings_defaultsToCookieTransport() {
    // Use case: Default browser settings read and write tokens through cookies and don't set token response headers.
    BrowserSettings settings = BrowserSettings.builder().build();

    // The default reader takes all three tokens from their cookies.
    var req = new HTTPRequest();
    req.addCookies(new Cookie("access_token", "ACCESS"), new Cookie("refresh_token", "REFRESH"),
        new Cookie("id_token", "ID"));
    Tokens read = settings.tokenReader().read(req);
    assertEquals(read.accessToken(), "ACCESS");
    assertEquals(read.refreshToken(), "REFRESH");
    assertEquals(read.idToken(), "ID");

    // The default writer sets cookies and no token response headers.
    var res = new HTTPResponse();
    settings.tokenWriter().write(req, res, new Tokens("NEW_ACCESS", "NEW_REFRESH", "NEW_ID", null));
    assertFalse(res.getCookies().isEmpty());
    assertNull(res.getHeader("X-Access-Token"));
  }

  @Test
  public void browserSettings_idTokenCookieNameRejectsHttpPrefixes() {
    // Use case: The id token cookie is readable by scripts, so a name with a prefix that requires HttpOnly is rejected
    // when the settings are built, in any letter case, rather than at the login callback.
    for (String name : List.of("__Http-id_token", "__Host-Http-id_token", "__HOST-HTTP-id_token")) {
      try {
        BrowserSettings.builder().idTokenCookieName(name).build();
        fail("Expected an IllegalStateException for [" + name + "]");
      } catch (IllegalStateException e) {
        assertTrue(e.getMessage().contains(name), e.getMessage());
      }
    }

    // The access and refresh token cookies are HttpOnly, so they may use the Http prefixes.
    BrowserSettings.builder()
                   .accessTokenCookieName("__Host-Http-access_token")
                   .refreshTokenCookieName("__Host-Http-refresh_token")
                   .build();
  }

  @Test
  public void browserSettings_sessionDefaults() {
    // Use case: Default browser settings provide the standard session paths and cookie names and non-null forbidden and
    // unavailable handlers.
    BrowserSettings settings = BrowserSettings.builder().build();
    assertEquals(settings.loginPath(), "/login");
    assertEquals(settings.callbackPath(), "/oidc/return");
    assertEquals(settings.logoutPath(), "/logout");
    assertEquals(settings.logoutReturnPath(), "/oidc/logout-return");
    assertEquals(settings.stateCookieName(), "oidc_state");
    assertEquals(settings.returnToCookieName(), "oidc_return_to");
    assertNotNull(settings.forbiddenHandler());
    assertNotNull(settings.unavailableHandler());
  }

  @Test
  public void browserSettings_tokenCookieNamesRejectNull() {
    // Use case: A null token cookie name is rejected by the builder method that received it, rather than failing later
    // when a cookie is read or written.
    assertThrows(NullPointerException.class, () -> BrowserSettings.builder().accessTokenCookieName(null));
    assertThrows(NullPointerException.class, () -> BrowserSettings.builder().idTokenCookieName(null));
    assertThrows(NullPointerException.class, () -> BrowserSettings.builder().refreshTokenCookieName(null));
  }
}
