/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.middleware;

import module java.base;
import module java.net.http;
import module org.lattejava.web;
import module org.testng;

import org.lattejava.web.tests.*;

import static org.testng.Assert.*;

public class SecurityHeadersTest extends BaseWebTest {
  private static final Map<String, String> LOCALHOST_DEFAULTS = Map.of(
      "Content-Security-Policy", "default-src 'self'; style-src 'self' https://fonts.googleapis.com; font-src 'self' https://fonts.gstatic.com; img-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'",
      "Cross-Origin-Embedder-Policy", "require-corp",
      "Cross-Origin-Opener-Policy", "same-origin",
      "Cross-Origin-Resource-Policy", "same-origin",
      "Permissions-Policy", "accelerometer=(), camera=(), geolocation=(), gyroscope=(), magnetometer=(), microphone=(), payment=(), usb=()",
      "Referrer-Policy", "no-referrer",
      "Strict-Transport-Security", "max-age=31536000; includeSubDomains; preload",
      "X-Content-Type-Options", "nosniff",
      "X-Frame-Options", "DENY",
      "X-XSS-Protection", "0"
  );

  private static void assertHeader(HttpResponse<?> response, String name, String expected) {
    assertEquals(response.headers().firstValue(name).orElse(null), expected, "Header [" + name + "] mismatch");
  }

  @Test
  public void cspOverload_addsHost() throws Exception {
    // Use case: The CSP builder overload adds a source on top of the default policy, and the localhost
    // upgrade-insecure-requests strip still applies.
    try (var web = new Web()) {
      web.install(SecurityHeaders.defaults()
                                 .contentSecurityPolicy(CSP.defaults()
                                                           .addStyleSrc("https://cdn.example.com")));
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/x");
      String csp = response.headers().firstValue("Content-Security-Policy").orElse(null);
      assertNotNull(csp, "Content-Security-Policy should be set");
      assertTrue(csp.contains("style-src 'self' https://fonts.googleapis.com https://cdn.example.com"),
          "CSP should include the added style-src host: [" + csp + "]");
      // Localhost UIR strip still applies on top of the CSP overload
      assertFalse(csp.contains("upgrade-insecure-requests"),
          "CSP should not contain upgrade-insecure-requests for localhost: [" + csp + "]");
    }
  }

  @Test
  public void cspOverloadNullSuppresses() throws Exception {
    // Use case: Passing a null CSP to the builder overload suppresses the Content-Security-Policy header.
    try (var web = new Web()) {
      web.install(SecurityHeaders.defaults()
                                 .contentSecurityPolicy((CSP) null));
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/x");
      assertFalse(response.headers().firstValue("Content-Security-Policy").isPresent(),
          "Content-Security-Policy should be suppressed");
    }
  }

  @Test
  public void nullSuppressesHeader() throws Exception {
    // Use case: Setting one header to null suppresses only that header and leaves the other defaults in place.
    try (var web = new Web()) {
      web.install(SecurityHeaders.defaults()
                                 .strictTransportSecurity(null));
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/x");
      assertFalse(response.headers().firstValue("Strict-Transport-Security").isPresent(),
          "Strict-Transport-Security should be suppressed");
      // Other headers still present
      assertHeader(response, "X-Frame-Options", "DENY");
    }
  }

  @Test
  public void overridesHeaderValue() throws Exception {
    // Use case: The string overload of contentSecurityPolicy replaces the default policy and leaves the other headers
    // at their defaults.
    try (var web = new Web()) {
      web.install(SecurityHeaders.defaults()
                                 .contentSecurityPolicy("default-src 'self'; script-src 'self' 'nonce-xyz'"));
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/x");
      assertHeader(response, "Content-Security-Policy", "default-src 'self'; script-src 'self' 'nonce-xyz'");
      // Other headers still at defaults
      assertHeader(response, "X-Frame-Options", "DENY");
    }
  }

  @Test
  public void csp_stripsUpgradeInsecureRequestsForLocalhost() throws Exception {
    // Use case: For a localhost request the CSP drops upgrade-insecure-requests so plain HTTP keeps working, and keeps
    // the rest of the policy.
    try (var web = new Web()) {
      web.install(SecurityHeaders.defaults());
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/x");
      String csp = response.headers().firstValue("Content-Security-Policy").orElse(null);
      assertNotNull(csp, "Content-Security-Policy should be set");
      assertFalse(csp.contains("upgrade-insecure-requests"),
          "CSP should not contain upgrade-insecure-requests when host is [localhost]: [" + csp + "]");
      assertTrue(csp.contains("default-src 'self'"),
          "Rest of CSP should be intact: [" + csp + "]");
    }
  }

  @Test
  public void csp_stripsUpgradeInsecureRequestsForLoopbackIP() throws Exception {
    // Use case: For a request to the loopback IP the CSP also drops upgrade-insecure-requests and keeps the rest of the
    // policy.
    try (var web = new Web()) {
      web.install(SecurityHeaders.defaults());
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpRequest request = HttpRequest.newBuilder()
                                       .uri(URI.create("http://127.0.0.1:" + PORT + "/x"))
                                       .GET()
                                       .build();
      HttpResponse<String> response = HttpClient.newHttpClient()
                                                .send(request, HttpResponse.BodyHandlers.ofString());
      String csp = response.headers().firstValue("Content-Security-Policy").orElse(null);
      assertNotNull(csp, "Content-Security-Policy should be set");
      assertFalse(csp.contains("upgrade-insecure-requests"),
          "CSP should not contain upgrade-insecure-requests when host is [127.0.0.1]: [" + csp + "]");
      assertTrue(csp.contains("default-src 'self'"),
          "Rest of CSP should be intact: [" + csp + "]");
    }
  }

  @Test
  public void defaults_emitsAllHeadersWithExpectedValues() throws Exception {
    // Use case: SecurityHeaders.defaults() sends every security header with its default value.
    try (var web = new Web()) {
      web.install(SecurityHeaders.defaults());
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/x");
      assertEquals(response.statusCode(), 200);
      assertHeader(response, "Strict-Transport-Security", "max-age=31536000; includeSubDomains; preload");
      assertHeader(response, "Content-Security-Policy",
          "default-src 'self'; style-src 'self' https://fonts.googleapis.com; font-src 'self' https://fonts.gstatic.com; img-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'");
      assertHeader(response, "X-Content-Type-Options", "nosniff");
      assertHeader(response, "X-Frame-Options", "DENY");
      assertHeader(response, "X-XSS-Protection", "0");
      assertHeader(response, "Referrer-Policy", "no-referrer");
      assertHeader(response, "Permissions-Policy",
          "accelerometer=(), camera=(), geolocation=(), gyroscope=(), magnetometer=(), microphone=(), payment=(), usb=()");
      assertHeader(response, "Cross-Origin-Opener-Policy", "same-origin");
      assertHeader(response, "Cross-Origin-Embedder-Policy", "require-corp");
      assertHeader(response, "Cross-Origin-Resource-Policy", "same-origin");
    }
  }

  @Test
  public void handlerCanOverrideHeader() throws Exception {
    // Use case: A header the handler sets itself replaces the middleware default.
    try (var web = new Web()) {
      web.install(SecurityHeaders.defaults());
      web.get("/x", (_, res) -> {
        res.setHeader("X-Frame-Options", "SAMEORIGIN");
        res.setStatus(200);
      });
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/x");
      assertHeader(response, "X-Frame-Options", "SAMEORIGIN");
    }
  }

  @Test
  public void headersPresentOn404() throws Exception {
    // Use case: A 404 for an unmatched route still carries the security headers.
    try (var web = new Web()) {
      web.install(SecurityHeaders.defaults());
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/nope");
      assertEquals(response.statusCode(), 404);
      assertHeader(response, "X-Frame-Options", "DENY");
      assertHeader(response, "Content-Security-Policy",
          "default-src 'self'; style-src 'self' https://fonts.googleapis.com; font-src 'self' https://fonts.gstatic.com; img-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self'");
    }
  }

  @Test
  public void upstreamMiddlewareHeaderIsKept() throws Exception {
    // Use case: SecurityHeaders leaves alone any header an upstream middleware already set, so the client gets the
    // upstream values.
    try (var web = new Web()) {
      web.install((req, res, chain) -> {
        res.setHeader("Content-Security-Policy", "default-src 'none'");
        res.setHeader("Cross-Origin-Embedder-Policy", "unsafe-none");
        res.setHeader("Cross-Origin-Opener-Policy", "unsafe-none");
        res.setHeader("Cross-Origin-Resource-Policy", "cross-origin");
        res.setHeader("Permissions-Policy", "geolocation=(self)");
        res.setHeader("Referrer-Policy", "origin");
        res.setHeader("Strict-Transport-Security", "max-age=0");
        res.setHeader("X-Content-Type-Options", "foo");
        res.setHeader("X-Frame-Options", "SAMEORIGIN");
        res.setHeader("X-XSS-Protection", "1");
        chain.next(req, res);
      });
      web.install(SecurityHeaders.defaults());
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/x");
      assertHeader(response, "Content-Security-Policy", "default-src 'none'");
      assertHeader(response, "Cross-Origin-Embedder-Policy", "unsafe-none");
      assertHeader(response, "Cross-Origin-Opener-Policy", "unsafe-none");
      assertHeader(response, "Cross-Origin-Resource-Policy", "cross-origin");
      assertHeader(response, "Permissions-Policy", "geolocation=(self)");
      assertHeader(response, "Referrer-Policy", "origin");
      assertHeader(response, "Strict-Transport-Security", "max-age=0");
      assertHeader(response, "X-Content-Type-Options", "foo");
      assertHeader(response, "X-Frame-Options", "SAMEORIGIN");
      assertHeader(response, "X-XSS-Protection", "1");
    }
  }

  @Test
  public void empty_emitsOnlyExplicitlySetHeader() throws Exception {
    // Use case: SecurityHeaders.empty() sends only the headers set on it explicitly.
    try (var web = new Web()) {
      web.install(SecurityHeaders.empty().xFrameOptions("SAMEORIGIN"));
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/x");
      assertHeader(response, "X-Frame-Options", "SAMEORIGIN");
      assertFalse(response.headers().firstValue("Content-Security-Policy").isPresent(),
          "Content-Security-Policy should not be emitted by empty()");
      assertFalse(response.headers().firstValue("Strict-Transport-Security").isPresent(),
          "Strict-Transport-Security should not be emitted by empty()");
      assertFalse(response.headers().firstValue("Referrer-Policy").isPresent(),
          "Referrer-Policy should not be emitted by empty()");
    }
  }

  @Test
  public void setterDoesNotMutateReceiver() throws Exception {
    // Use case: A setter returns a new SecurityHeaders and leaves the original unchanged.
    // The setter returns a new instance.
    SecurityHeaders base = SecurityHeaders.defaults();
    SecurityHeaders derived = base.xFrameOptions("SAMEORIGIN");
    assertNotSame(base, derived, "Setter must return a new instance");

    // The original instance still sends the default header.
    try (var web = new Web()) {
      web.install(base);
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/x");
      assertHeader(response, "X-Frame-Options", "DENY");
    }
  }

  @DataProvider
  public static Object[][] headerSetters() {
    return new Object[][]{
        {"Cross-Origin-Embedder-Policy", (BiFunction<SecurityHeaders, String, SecurityHeaders>) SecurityHeaders::crossOriginEmbedderPolicy, "credentialless"},
        {"Cross-Origin-Opener-Policy", (BiFunction<SecurityHeaders, String, SecurityHeaders>) SecurityHeaders::crossOriginOpenerPolicy, "same-origin-allow-popups"},
        {"Cross-Origin-Resource-Policy", (BiFunction<SecurityHeaders, String, SecurityHeaders>) SecurityHeaders::crossOriginResourcePolicy, "cross-origin"},
        {"Permissions-Policy", (BiFunction<SecurityHeaders, String, SecurityHeaders>) SecurityHeaders::permissionsPolicy, "camera=(self)"},
        {"Referrer-Policy", (BiFunction<SecurityHeaders, String, SecurityHeaders>) SecurityHeaders::referrerPolicy, "strict-origin-when-cross-origin"},
        {"X-Content-Type-Options", (BiFunction<SecurityHeaders, String, SecurityHeaders>) SecurityHeaders::xContentTypeOptions, "nosniff, other"},
        {"X-XSS-Protection", (BiFunction<SecurityHeaders, String, SecurityHeaders>) SecurityHeaders::xXSSProtection, "1; mode=block"}
    };
  }

  private static void assertSecurityHeaders(HttpResponse<?> response, Map<String, String> expected) {
    Map<String, String> actual = new TreeMap<>();
    for (String name : LOCALHOST_DEFAULTS.keySet()) {
      response.headers().firstValue(name).ifPresent(value -> actual.put(name, value));
    }

    assertEquals(actual, expected);
  }

  @Test
  public void csp_keepsUpgradeInsecureRequestsForOtherHosts() throws Exception {
    // Use case: For a request to any host other than localhost, such as one a proxy forwards for a public host name,
    // the CSP keeps upgrade-insecure-requests.
    try (var web = new Web()) {
      web.install(SecurityHeaders.defaults());
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpRequest request = HttpRequest.newBuilder(URI.create(BASE_URL + "/x"))
                                       .header("X-Forwarded-Host", "app.example.com")
                                       .GET()
                                       .build();
      try (HttpClient client = HttpClient.newHttpClient()) {
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertHeader(response, "Content-Security-Policy", CSPTest.DEFAULT);
      }
    }
  }

  @Test(dataProvider = "headerSetters")
  public void headerSetter_setsAndClearsHeader(String header, BiFunction<SecurityHeaders, String, SecurityHeaders> setter,
                                               String value) throws Exception {
    // Use case: Each header setter replaces only its header's default value, and a null value removes only that
    // header.
    try (var web = new Web()) {
      web.prefix("/set", p -> {
        p.install(setter.apply(SecurityHeaders.defaults(), value));
        p.get("/x", (_, res) -> res.setStatus(200));
      });
      web.prefix("/cleared", p -> {
        p.install(setter.apply(SecurityHeaders.defaults(), null));
        p.get("/x", (_, res) -> res.setStatus(200));
      });
      web.start(PORT);

      // The set value replaces the default and the other headers keep theirs.
      Map<String, String> expected = new TreeMap<>(LOCALHOST_DEFAULTS);
      expected.put(header, value);
      assertSecurityHeaders(send("GET", "/set/x"), expected);

      // A null value removes the header and the other headers keep theirs.
      expected.remove(header);
      assertSecurityHeaders(send("GET", "/cleared/x"), expected);
    }
  }
}
