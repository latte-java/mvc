/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests;

import module java.base;
import module java.net.http;
import module org.lattejava.http;
import module org.lattejava.web;
import module org.testng;

import static org.testng.Assert.*;

/**
 * Tests the Coookies class.
 *
 * @author Brian Pontarelli
 */
public class CookiesTest extends BaseWebTest {
  @DataProvider
  public static Object[][] prefixConflicts() {
    return new Object[][]{
        // __Host- requires Secure, no Domain and the root path.
        {"__Host-session", (UnaryOperator<Cookies.PlainWriteBuilder>) b -> b.secure(false),
            "Cookie [__Host-session] has a prefix that requires Secure, but secure(false) was set"},
        {"__Host-session", (UnaryOperator<Cookies.PlainWriteBuilder>) b -> b.domain("example.com"),
            "Cookie [__Host-session] has the [__Host-] prefix, which forbids a domain, but the domain is [example.com]"},
        {"__Host-session", (UnaryOperator<Cookies.PlainWriteBuilder>) b -> b.path("/auth"),
            "Cookie [__Host-session] has the [__Host-] prefix, which requires the path [/], but the path is [/auth]"},

        // __Host-Http- keeps the __Host- rules and adds HttpOnly.
        {"__Host-Http-session", (UnaryOperator<Cookies.PlainWriteBuilder>) b -> b.domain("example.com"),
            "Cookie [__Host-Http-session] has the [__Host-] prefix, which forbids a domain, but the domain is [example.com]"},
        {"__Host-Http-session", (UnaryOperator<Cookies.PlainWriteBuilder>) b -> b.path("/auth"),
            "Cookie [__Host-Http-session] has the [__Host-] prefix, which requires the path [/], but the path is [/auth]"},
        {"__Host-Http-session", (UnaryOperator<Cookies.PlainWriteBuilder>) b -> b.httpOnly(false),
            "Cookie [__Host-Http-session] has a prefix that requires HttpOnly, but httpOnly(false) was set"},

        // __Http- requires Secure and HttpOnly.
        {"__Http-session", (UnaryOperator<Cookies.PlainWriteBuilder>) b -> b.secure(false),
            "Cookie [__Http-session] has a prefix that requires Secure, but secure(false) was set"},
        {"__Http-session", (UnaryOperator<Cookies.PlainWriteBuilder>) b -> b.httpOnly(false),
            "Cookie [__Http-session] has a prefix that requires HttpOnly, but httpOnly(false) was set"},

        // __Secure- requires Secure.
        {"__Secure-pref", (UnaryOperator<Cookies.PlainWriteBuilder>) b -> b.secure(false),
            "Cookie [__Secure-pref] has a prefix that requires Secure, but secure(false) was set"}
    };
  }

  private static byte[] key(int b) {
    byte[] bytes = new byte[32];
    Arrays.fill(bytes, (byte) b);
    return bytes;
  }

  @Test
  public void autoSecureBasedOnXForwardedProto() throws Exception {
    // Use case: The Secure attribute follows the request's scheme, including a scheme reported by X-Forwarded-Proto.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("prefs", "dark").to(req, res));
      web.start(PORT);

      try (HttpClient client = HttpClient.newBuilder().build()) {
        // A plain HTTP request gets a cookie without Secure.
        HttpRequest insecure = HttpRequest.newBuilder(URI.create(BASE_URL + "/set")).GET().build();
        HttpResponse<String> response1 = client.send(insecure, HttpResponse.BodyHandlers.ofString());
        assertFalse(getCookie(response1, "prefs").secure, "Secure should be false over plain http://localhost");

        // A request forwarded from HTTPS gets a cookie with Secure.
        HttpRequest forwarded = HttpRequest.newBuilder(URI.create(BASE_URL + "/set"))
                                           .header("X-Forwarded-Proto", "https")
                                           .GET().build();
        HttpResponse<String> response2 = client.send(forwarded, HttpResponse.BodyHandlers.ofString());
        assertTrue(getCookie(response2, "prefs").secure, "Secure should be true with X-Forwarded-Proto: https");
      }
    }
  }

  @Test
  public void clearEmitsMaxAgeZeroAndDefaultPath() throws Exception {
    // Use case: Clearing a cookie writes an empty, immediately expiring cookie on the default path.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/clear", (req, res) -> cookies.clear("prefs").from(req, res));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/clear");
      Cookie cookie = getCookie(response, "prefs");
      assertNotNull(cookie);
      assertEquals(cookie.value, "");
      assertEquals(cookie.maxAge, Long.valueOf(0));
      assertEquals(cookie.path, "/");
    }
  }

  @Test
  public void defaultAttributesAreApplied() throws Exception {
    // Use case: A cookie written with no overrides is HttpOnly, SameSite Strict and a session cookie with no Max-Age.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("prefs", "dark").to(req, res));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/set");
      Cookie cookie = getCookie(response, "prefs");
      assertTrue(cookie.httpOnly, "HttpOnly should default to true");
      assertEquals(cookie.sameSite, Cookie.SameSite.Strict);
      assertNull(cookie.maxAge, "Max-Age should be unset by default");
    }
  }

  @Test
  public void defaultPathIsSlash() throws Exception {
    // Use case: A cookie written with no path override is scoped to the root path.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("prefs", "dark").to(req, res));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/set");
      Cookie cookie = getCookie(response, "prefs");
      assertEquals(cookie.path, "/");
    }
  }

  @Test
  public void encryptedAADBoundToCookieName() throws Exception {
    // Use case: The cookie name is bound into the encryption, so an encrypted value replayed under another name fails
    // with DECRYPT_FAILED.
    Cookies cookies = Cookies.encryptionKeys(key(0x11));
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("prefs", "secret").encrypted().to(req, res));
      web.get("/read-session", (req, res) -> {
        try {
          cookies.read("session").encrypted().from(req);
          res.setStatus(200);
        } catch (CookieIntegrityException e) {
          res.setStatus(418);
          res.getOutputStream().write(e.reason().name().getBytes(StandardCharsets.UTF_8));
        }
      });
      web.start(PORT);

      // Encrypt a value under one cookie name.
      HttpResponse<String> setResp = send("GET", "/set");
      String wire = getCookie(setResp, "prefs").value;

      // Replaying it under a different name fails decryption.
      HttpResponse<String> echoResp = get("/read-session", "session=" + wire);
      assertEquals(echoResp.statusCode(), 418);
      assertEquals(echoResp.body(), "DECRYPT_FAILED");
    }
  }

  @Test
  public void encryptedKeyRotation() throws Exception {
    // Use case: A cookie encrypted with an old key still decrypts when that key follows a newer one in the key list,
    // and fails with DECRYPT_FAILED once the key is dropped.
    byte[] keyA = key(0x11);
    byte[] keyB = key(0x22);
    byte[] keyC = key(0x33);

    Cookies cookiesA = Cookies.encryptionKeys(keyA);
    Cookies cookiesBA = Cookies.encryptionKeys(keyB, keyA);
    Cookies cookiesC = Cookies.encryptionKeys(keyC);

    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookiesA.write("session", "secret").encrypted().to(req, res));
      web.get("/echo-rotated", (req, res) -> {
        String v = cookiesBA.read("session").encrypted().from(req);
        res.setStatus(200);
        res.getOutputStream().write(v.getBytes(StandardCharsets.UTF_8));
      });
      web.get("/echo-dropped", (req, res) -> {
        try {
          cookiesC.read("session").encrypted().from(req);
          res.setStatus(200);
        } catch (CookieIntegrityException e) {
          res.setStatus(418);
          res.getOutputStream().write(e.reason().name().getBytes(StandardCharsets.UTF_8));
        }
      });
      web.start(PORT);

      // Encrypt a cookie with the old key.
      HttpResponse<String> setResp = send("GET", "/set");
      String wire = getCookie(setResp, "session").value;

      // A helper with the new key first and the old key after it still decrypts it.
      HttpResponse<String> rotatedResp = get("/echo-rotated", "session=" + wire);
      assertEquals(rotatedResp.body(), "secret");

      // A helper without the old key fails to decrypt it.
      HttpResponse<String> droppedResp = get("/echo-dropped", "session=" + wire);
      assertEquals(droppedResp.statusCode(), 418);
      assertEquals(droppedResp.body(), "DECRYPT_FAILED");
    }
  }

  @Test
  public void encryptedOnNoKeysHelperThrows() {
    // Use case: encrypted() on a write or read from a helper with no encryption keys throws IllegalStateException.
    Cookies cookies = Cookies.newInstance();
    IllegalStateException writeEx = expectThrows(IllegalStateException.class,
        () -> cookies.write("session", "v").encrypted());
    assertEquals(writeEx.getMessage(), "Cookies helper was not configured with encryption keys");

    IllegalStateException readEx = expectThrows(IllegalStateException.class,
        () -> cookies.read("session").encrypted());
    assertEquals(readEx.getMessage(), "Cookies helper was not configured with encryption keys");
  }

  @Test
  public void encryptedReadMalformedNonBase64URL() throws Exception {
    // Use case: An encrypted read of a value that isn't valid base64url fails with MALFORMED.
    Cookies cookies = Cookies.encryptionKeys(key(0x11));
    try (var web = new Web()) {
      web.get("/echo", (req, res) -> {
        try {
          cookies.read("session").encrypted().from(req);
          res.setStatus(200);
        } catch (CookieIntegrityException e) {
          res.setStatus(418);
          res.getOutputStream().write(e.reason().name().getBytes(StandardCharsets.UTF_8));
        }
      });
      web.start(PORT);

      HttpResponse<String> resp = get("/echo", "session=not!base64!!!");
      assertEquals(resp.statusCode(), 418);
      assertEquals(resp.body(), "MALFORMED");
    }
  }

  @Test
  public void encryptedReadMalformedTooShort() throws Exception {
    // Use case: An encrypted read of a valid base64url value too short to hold ciphertext fails with MALFORMED.
    Cookies cookies = Cookies.encryptionKeys(key(0x11));
    String tooShort = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[27]);
    try (var web = new Web()) {
      web.get("/echo", (req, res) -> {
        try {
          cookies.read("session").encrypted().from(req);
          res.setStatus(200);
        } catch (CookieIntegrityException e) {
          res.setStatus(418);
          res.getOutputStream().write(e.reason().name().getBytes(StandardCharsets.UTF_8));
        }
      });
      web.start(PORT);

      HttpResponse<String> resp = get("/echo", "session=" + tooShort);
      assertEquals(resp.statusCode(), 418);
      assertEquals(resp.body(), "MALFORMED");
    }
  }

  @Test
  public void encryptedReadOfTamperedValueThrows() throws Exception {
    // Use case: An encrypted cookie with a single flipped bit fails to decrypt with DECRYPT_FAILED.
    Cookies cookies = Cookies.encryptionKeys(key(0x11));
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("session", "secret").encrypted().to(req, res));
      web.get("/echo", (req, res) -> {
        try {
          cookies.read("session").encrypted().from(req);
          res.setStatus(200);
        } catch (CookieIntegrityException e) {
          res.setStatus(418);
          res.getOutputStream().write(e.reason().name().getBytes(StandardCharsets.UTF_8));
        }
      });
      web.start(PORT);

      // Write an encrypted cookie.
      HttpResponse<String> setResp = send("GET", "/set");
      String wire = getCookie(setResp, "session").value;

      // Flip one bit in the ciphertext.
      byte[] raw = Base64.getUrlDecoder().decode(wire);
      raw[20] = (byte) (raw[20] ^ 0x01);
      String tampered = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);

      // Sending the tampered value back fails decryption.
      HttpResponse<String> echoResp = get("/echo", "session=" + tampered);
      assertEquals(echoResp.statusCode(), 418);
      assertEquals(echoResp.body(), "DECRYPT_FAILED");
    }
  }

  @Test
  public void encryptedRoundtrip() throws Exception {
    // Use case: A cookie written encrypted reads back as the original plaintext.
    Cookies cookies = Cookies.encryptionKeys(key(0x11));
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("session", "secret-value").encrypted().to(req, res));
      web.get("/echo", (req, res) -> {
        String v = cookies.read("session").encrypted().from(req);
        res.setStatus(200);
        res.getOutputStream().write((v == null ? "<null>" : v).getBytes(StandardCharsets.UTF_8));
      });
      web.start(PORT);

      // The value on the wire is ciphertext.
      HttpResponse<String> setResp = send("GET", "/set");
      Cookie cookie = getCookie(setResp, "session");
      assertNotNull(cookie);
      assertNotEquals(cookie.value, "secret-value", "Cookie value should be ciphertext, not plaintext");

      // Sending the cookie back decrypts it to the original value.
      HttpResponse<String> echoResp = get("/echo", "session=" + cookie.value);
      assertEquals(echoResp.body(), "secret-value");
    }
  }

  @Test
  public void encryptionKeysFromSecretKey() throws Exception {
    // Use case: A helper built from an AES SecretKey encrypts a cookie that reads back as the original plaintext.
    SecretKeySpec sk = new SecretKeySpec(key(0x33), "AES");
    Cookies cookies = Cookies.encryptionKeys(sk);
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("session", "fromSk").encrypted().to(req, res));
      web.get("/echo", (req, res) -> {
        String v = cookies.read("session").encrypted().from(req);
        res.setStatus(200);
        res.getOutputStream().write(v.getBytes(StandardCharsets.UTF_8));
      });
      web.start(PORT);

      HttpResponse<String> setResp = send("GET", "/set");
      String wire = getCookie(setResp, "session").value;
      HttpResponse<String> echoResp = get("/echo", "session=" + wire);
      assertEquals(echoResp.body(), "fromSk");
    }
  }

  @Test
  public void encryptionKeysRejectsNonAESSecretKey() {
    // Use case: A non-AES SecretKey throws IllegalArgumentException naming the required and given algorithms.
    SecretKey hmac = new SecretKeySpec(key(0x44), "HmacSHA256");
    IllegalArgumentException ex = expectThrows(IllegalArgumentException.class,
        () -> Cookies.encryptionKeys(hmac));
    assertEquals(ex.getMessage(), "Encryption key algorithm must be [AES]: [HmacSHA256]");
  }

  @Test
  public void encryptionKeysRejectsWrongLength() {
    // Use case: A raw key that isn't the AES-256 key length throws IllegalArgumentException reporting the given length.
    IllegalArgumentException ex = expectThrows(IllegalArgumentException.class,
        () -> Cookies.encryptionKeys(new byte[16]));
    assertEquals(ex.getMessage(), "Encryption key must be 32 bytes for AES-256: [16]");
  }

  @Test
  public void encryptionKeysRejectsZeroArgs() {
    // Use case: encryptionKeys() with no keys throws IllegalArgumentException pointing the caller to
    // Cookies.newInstance.
    IllegalArgumentException ex = expectThrows(IllegalArgumentException.class,
        () -> Cookies.encryptionKeys(new byte[0][]));
    assertTrue(ex.getMessage().contains("Cookies.newInstance"),
        "Should steer caller toward newInstance(); message was [" + ex.getMessage() + "]");
  }

  @Test
  public void hostHttpPrefixClearIsSecureHttpOnlyAtRoot() {
    // Use case: Clearing a __Host-Http- cookie on a plain-HTTP request. The clearing cookie must have every attribute
    // the prefix requires, or the browser rejects it and the original cookie survives.
    var res = new HTTPResponse();
    Cookies.newInstance().clear("__Host-Http-session").from(new HTTPRequest(), res);
    Cookie cookie = res.getCookies().getFirst();
    assertTrue(cookie.secure);
    assertTrue(cookie.httpOnly);
    assertEquals(cookie.path, "/");
    assertNull(cookie.domain);
    assertEquals(cookie.maxAge, Long.valueOf(0));
  }

  @Test
  public void hostHttpPrefixWritesSecureHttpOnlyOverPlainHTTP() throws Exception {
    // Use case: The app sits behind a TLS proxy that sends no X-Forwarded-Proto, so the request looks like plain HTTP.
    // A __Host-Http- cookie still goes out on the wire with Secure, HttpOnly, Path=/ and no Domain.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("__Host-Http-session", "v").to(req, res));
      web.start(PORT);

      Cookie cookie = getCookie(send("GET", "/set"), "__Host-Http-session");
      assertNotNull(cookie);
      assertTrue(cookie.secure);
      assertTrue(cookie.httpOnly);
      assertEquals(cookie.path, "/");
      assertNull(cookie.domain);
    }
  }

  @Test
  public void hostPrefixAllowsHttpOnlyFalse() {
    // Use case: Only the Http prefixes require HttpOnly. A __Host- cookie that a script needs to read can still turn
    // it off.
    var res = new HTTPResponse();
    Cookies.newInstance().write("__Host-csrf", "v").httpOnly(false).to(new HTTPRequest(), res);
    Cookie cookie = res.getCookies().getFirst();
    assertFalse(cookie.httpOnly);
    assertTrue(cookie.secure);
  }

  @Test
  public void hostPrefixClearIsSecureAtRoot() {
    // Use case: Clearing a __Host- cookie on a plain-HTTP request. The clearing cookie must have Secure, Path=/ and
    // Max-Age=0, or the browser rejects it and the original cookie survives.
    var res = new HTTPResponse();
    Cookies.newInstance().clear("__Host-session").from(new HTTPRequest(), res);
    Cookie cookie = res.getCookies().getFirst();
    assertTrue(cookie.secure);
    assertEquals(cookie.path, "/");
    assertEquals(cookie.maxAge, Long.valueOf(0));
  }

  @Test
  public void hostPrefixIsCaseInsensitive() {
    // Use case: Browsers match cookie prefixes case-insensitively, so __HOST- gets Secure on a plain-HTTP request. A
    // name that only resembles the prefix (_Host-) is an ordinary cookie.
    var res = new HTTPResponse();
    Cookies.newInstance().write("__HOST-session", "v").to(new HTTPRequest(), res);
    assertTrue(res.getCookies().getFirst().secure);

    // One underscore is not the prefix, so Secure follows the plain-HTTP request.
    res = new HTTPResponse();
    Cookies.newInstance().write("_Host-session", "v").to(new HTTPRequest(), res);
    assertFalse(res.getCookies().getFirst().secure);
  }

  @Test
  public void hostPrefixWritesSecureOverPlainHTTP() throws Exception {
    // Use case: The app sits behind a TLS proxy that sends no X-Forwarded-Proto, so the request looks like plain HTTP.
    // A __Host- cookie still goes out on the wire with Secure, Path=/ and no Domain.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("__Host-session", "v").to(req, res));
      web.start(PORT);

      // Without the prefix rule, Secure would follow the plain-HTTP scheme and browsers would drop the cookie.
      Cookie cookie = getCookie(send("GET", "/set"), "__Host-session");
      assertNotNull(cookie);
      assertTrue(cookie.secure);
      assertEquals(cookie.path, "/");
      assertNull(cookie.domain);
    }
  }

  @Test
  public void httpPrefixIsCaseInsensitive() {
    // Use case: Browsers match cookie prefixes case-insensitively, so __HTTP- gets Secure on a plain-HTTP request.
    var res = new HTTPResponse();
    Cookies.newInstance().write("__HTTP-session", "v").to(new HTTPRequest(), res);
    assertTrue(res.getCookies().getFirst().secure);
  }

  @Test
  public void httpPrefixWritesSecureHttpOnlyAndKeepsPathAndDomain() {
    // Use case: A __Http- cookie on a plain-HTTP request gets Secure and HttpOnly. Unlike __Host-Http-, it keeps the
    // path and domain the caller set.
    var res = new HTTPResponse();
    Cookies.newInstance().write("__Http-session", "v").path("/app").domain("example.com").to(new HTTPRequest(), res);
    Cookie cookie = res.getCookies().getFirst();
    assertTrue(cookie.secure);
    assertTrue(cookie.httpOnly);
    assertEquals(cookie.path, "/app");
    assertEquals(cookie.domain, "example.com");
  }

  @Test
  public void perCookieOverridesAreApplied() throws Exception {
    // Use case: Each per-cookie attribute setter overrides its default on the Set-Cookie header.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("prefs", "dark")
                                           .path("/app")
                                           .domain("example.com")
                                           .maxAge(Duration.ofMinutes(15))
                                           .httpOnly(false)
                                           .secure(true)
                                           .sameSite(Cookie.SameSite.Lax)
                                           .to(req, res));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/set");
      Cookie cookie = getCookie(response, "prefs");
      assertEquals(cookie.path, "/app");
      assertEquals(cookie.domain, "example.com");
      assertEquals(cookie.maxAge, Long.valueOf(15 * 60));
      assertFalse(cookie.httpOnly);
      assertTrue(cookie.secure);
      assertEquals(cookie.sameSite, Cookie.SameSite.Lax);
    }
  }

  @Test(dataProvider = "prefixConflicts")
  public void prefixRejectsConflictingAttribute(String name, UnaryOperator<Cookies.PlainWriteBuilder> attribute,
                                                String message) {
    // Use case: Asking for an attribute that a cookie name prefix forbids throws IllegalStateException naming the
    // cookie and the conflict, rather than writing a cookie the browser drops.
    var builder = attribute.apply(Cookies.newInstance().write(name, "v"));
    var e = expectThrows(IllegalStateException.class, () -> builder.to(new HTTPRequest(), new HTTPResponse()));
    assertEquals(e.getMessage(), message);
  }

  @Test
  public void readReturnsNullWhenCookieAbsent() throws Exception {
    // Use case: Reading a cookie the request doesn't carry returns null.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/echo", (req, res) -> {
        String v = cookies.read("prefs").from(req);
        res.setStatus(200);
        res.getOutputStream().write((v == null ? "<null>" : v).getBytes(StandardCharsets.UTF_8));
      });
      web.start(PORT);

      HttpResponse<String> response = get("/echo", null);
      assertEquals(response.body(), "<null>");
    }
  }

  @Test
  public void readReturnsRawCookieValue() throws Exception {
    // Use case: A plain read returns the cookie value exactly as the request sent it.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/echo", (req, res) -> {
        String v = cookies.read("prefs").from(req);
        res.setStatus(200);
        res.getOutputStream().write((v == null ? "<null>" : v).getBytes(StandardCharsets.UTF_8));
      });
      web.start(PORT);

      HttpResponse<String> response = get("/echo", "prefs=dark");
      assertEquals(response.body(), "dark");
    }
  }

  @Test
  public void securePrefixWritesSecureAndKeepsPathAndDomain() {
    // Use case: A __Secure- cookie on a plain-HTTP request gets Secure. Unlike __Host-, it keeps the path and domain
    // the caller set.
    var res = new HTTPResponse();
    Cookies.newInstance().write("__Secure-pref", "v").path("/app").domain("example.com").to(new HTTPRequest(), res);
    Cookie cookie = res.getCookies().getFirst();
    assertTrue(cookie.secure);
    assertEquals(cookie.path, "/app");
    assertEquals(cookie.domain, "example.com");
  }

  @Test
  public void writePlaintextRoundtrip() throws Exception {
    // Use case: A plain write sends the value unencrypted in the Set-Cookie header, and a plain read of that cookie
    // returns the same value.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/set", (req, res) -> cookies.write("prefs", "dark").to(req, res));
      web.get("/echo", (req, res) -> {
        String v = cookies.read("prefs").from(req);
        res.setStatus(200);
        res.getOutputStream().write((v == null ? "<null>" : v).getBytes(StandardCharsets.UTF_8));
      });
      web.start(PORT);

      // The value on the wire is the plaintext.
      HttpResponse<String> response = send("GET", "/set");
      Cookie cookie = getCookie(response, "prefs");
      assertNotNull(cookie, "Set-Cookie header missing");
      assertEquals(cookie.value, "dark");

      // Sending the cookie back reads the same value.
      HttpResponse<String> echoResp = get("/echo", "prefs=" + cookie.value);
      assertEquals(echoResp.body(), "dark");
    }
  }

  @DataProvider
  public static Object[][] clearWithPrefixConflicts() {
    return new Object[][]{
        {(UnaryOperator<Cookies.ClearBuilder>) b -> b.domain("example.com"), "Cookie [__Host-session] has the [__Host-] prefix, which forbids a domain, but the domain is [example.com]"},
        {(UnaryOperator<Cookies.ClearBuilder>) b -> b.path("/app"), "Cookie [__Host-session] has the [__Host-] prefix, which requires the path [/], but the path is [/app]"}
    };
  }

  @DataProvider
  public static Object[][] encryptedWriteOrders() {
    return new Object[][]{
        {"attributes before encrypted()", (Function<Cookies, Cookies.EncryptedWriteBuilder>) c -> withAttributes(c.write("session", "secret-value")).encrypted()},
        {"attributes after encrypted()", (Function<Cookies, Cookies.EncryptedWriteBuilder>) c -> withAttributes(c.write("session", "secret-value").encrypted())}
    };
  }

  /**
   * Sets every attribute to a value other than its default.
   */
  private static <T extends Cookies.WriteBuilder<T>> T withAttributes(T builder) {
    return builder.path("/app")
                  .domain("example.com")
                  .maxAge(Duration.ofMinutes(15))
                  .httpOnly(false)
                  .secure(true)
                  .sameSite(Cookie.SameSite.None);
  }

  @Test
  public void clearWithDomainAndPath() throws Exception {
    // Use case: Clearing a cookie with a domain and path writes an empty, immediately expiring cookie with that domain
    // and path, so it matches the cookie it replaces.
    Cookies cookies = Cookies.newInstance();
    try (var web = new Web()) {
      web.get("/clear", (req, res) -> cookies.clear("prefs").domain("example.com").path("/app").from(req, res));
      web.start(PORT);

      Cookie cookie = getCookie(send("GET", "/clear"), "prefs");
      assertNotNull(cookie);
      assertEquals(cookie.value, "");
      assertEquals(cookie.maxAge, Long.valueOf(0));
      assertEquals(cookie.domain, "example.com");
      assertEquals(cookie.path, "/app");
      assertTrue(cookie.httpOnly);
      assertFalse(cookie.secure);
      assertEquals(cookie.sameSite, Cookie.SameSite.Strict);
    }
  }

  @Test(dataProvider = "clearWithPrefixConflicts")
  public void clearWithDomainOrPath_hostPrefixThrows(UnaryOperator<Cookies.ClearBuilder> attribute, String message) {
    // Use case: Clearing a __Host- cookie with a domain or a path other than the root throws IllegalStateException
    // rather than writing a clear the browser refuses.
    Cookies.ClearBuilder clear = attribute.apply(Cookies.newInstance().clear("__Host-session"));
    IllegalStateException e = expectThrows(IllegalStateException.class, () -> clear.from(new HTTPRequest(), new HTTPResponse()));
    assertEquals(e.getMessage(), message);
  }

  @Test(dataProvider = "encryptedWriteOrders")
  public void encryptedWithAttributes(String order, Function<Cookies, Cookies.EncryptedWriteBuilder> write)
      throws Exception {
    // Use case: An encrypted cookie carries every attribute set on its builder, whether set before or after
    // encrypted(), and its value still decrypts to the plaintext.
    Cookies cookies = Cookies.encryptionKeys(key(0x11));
    try (var web = new Web()) {
      web.get("/set", (req, res) -> write.apply(cookies).to(req, res));
      web.get("/echo", (req, res) -> {
        res.setStatus(200);
        res.getWriter().write(cookies.read("session").encrypted().from(req));
      });
      web.start(PORT);

      // The cookie carries the attributes.
      Cookie cookie = getCookie(send("GET", "/set"), "session");
      assertNotNull(cookie, order);
      assertEquals(cookie.path, "/app", order);
      assertEquals(cookie.domain, "example.com", order);
      assertEquals(cookie.maxAge, Long.valueOf(15 * 60), order);
      assertFalse(cookie.httpOnly, order);
      assertTrue(cookie.secure, order);
      assertEquals(cookie.sameSite, Cookie.SameSite.None, order);

      // The value is ciphertext that decrypts to the plaintext.
      assertNotEquals(cookie.value, "secret-value", order);
      assertEquals(get("/echo", "session=" + cookie.value).body(), "secret-value", order);
    }
  }
}
