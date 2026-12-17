/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.test;

import module java.base;
import module org.lattejava.http;
import module org.lattejava.web;
import module org.lattejava.web.tests;
import module org.testng;

import static org.testng.Assert.*;

/**
 * Tests for the {@link CookieJar} that {@link WebTest} keeps between requests. The server under test sets whatever
 * {@code Set-Cookie} header the test asks for and echoes back the {@code Cookie} header it receives.
 */
public class CookieJarTest extends BaseWebTest {
  @DataProvider
  public static Object[][] removingSetCookies() {
    return new Object[][]{
        {"session=new; Max-Age=0"},
        {"session=new; Max-Age=-1"},
        {"session=new; Expires=Thu, 01 Jan 1970 00:00:00 GMT"},
    };
  }

  @DataProvider
  public static Object[][] storingSetCookies() {
    return new Object[][]{
        {"session=new; Max-Age=60"},
        {"session=new; Expires=Thu, 31 Dec 2099 23:59:59 GMT"},
    };
  }

  private static Web cookieServer() {
    return new Web().get("/set", (req, res) -> res.addHeader("Set-Cookie", req.getHeader("X-Set-Cookie")))
                    .get("/echo", (req, res) -> {
                      String cookie = req.getHeader("Cookie");
                      res.getWriter().write(cookie == null ? "none" : cookie);
                    })
                    .start(PORT);
  }

  @Test
  public void requestHeader_skipsExpiredCookies() {
    // Use case: A cookie in the jar whose expiry has passed isn't sent, and a jar holding only expired cookies sends
    // no Cookie header at all.
    Cookie expired = new Cookie("expired", "old");
    expired.expires = ZonedDateTime.now(ZoneOffset.UTC).minusMinutes(1);

    try (var _ = cookieServer()) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withCookie(expired)
                       .withCookie("live", "value")
                       .get("/echo")
                       .assertBodyAs(string, s -> s.equalTo("live=value"))

                       .reset()
                       .withCookie(expired)
                       .get("/echo")
                       .assertBodyAs(string, s -> s.equalTo("none"));
    }
  }

  @Test(dataProvider = "removingSetCookies")
  public void update_expiredSetCookieRemovesCookie(String setCookie) {
    // Use case: A Set-Cookie with a non-positive Max-Age or a past Expires deletes the cookie from the jar, so the next
    // request doesn't send it.
    try (var _ = cookieServer()) {
      var tester = new WebTest(PORT).withCookie("session", "old");
      tester.withHeader("X-Set-Cookie", setCookie)
            .get("/set")
            .assertStatus(200);
      assertNull(tester.cookies.get("session"));

      // The next request goes out without the deleted cookie.
      tester.clearRequestState();
      tester.get("/echo")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("none"));
    }
  }

  @Test
  public void update_namelessSetCookieIgnored() {
    // Use case: A Set-Cookie header without a cookie name is skipped and leaves the jar unchanged.
    try (var _ = cookieServer()) {
      new WebTest(PORT).withCookie("session", "old")
                       .withHeader("X-Set-Cookie", "=value")
                       .get("/set")
                       .assertCookie("session", "old");
    }
  }

  @Test(dataProvider = "storingSetCookies")
  public void update_unexpiredSetCookieReplacesCookie(String setCookie) {
    // Use case: A Set-Cookie with a positive Max-Age or a future Expires replaces the cookie in the jar, and the next
    // request sends the new value.
    try (var _ = cookieServer()) {
      var tester = new WebTest(PORT).withCookie("session", "old");
      tester.withHeader("X-Set-Cookie", setCookie)
            .get("/set")
            .assertCookie("session", "new");

      // The next request carries the replacement value.
      tester.clearRequestState();
      tester.get("/echo")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("session=new"));
    }
  }
}
