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

public class OriginChecksTest extends BaseWebTest {
  @Test(expectedExceptions = IllegalArgumentException.class)
  public void constructor_rejectsEmptyList() {
    // Use case: An empty allowed-origins list throws IllegalArgumentException.
    new OriginChecks(List.of());
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void constructor_rejectsURIWithFragment() {
    // Use case: An allowed origin with a fragment throws IllegalArgumentException.
    new OriginChecks(List.of(URI.create("https://example.com#frag")));
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void constructor_rejectsURIWithPath() {
    // Use case: An allowed origin with a path throws IllegalArgumentException.
    new OriginChecks(List.of(URI.create("https://example.com/admin")));
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void constructor_rejectsURIWithQuery() {
    // Use case: An allowed origin with a query string throws IllegalArgumentException.
    new OriginChecks(List.of(URI.create("https://example.com?x=1")));
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void constructor_rejectsURIWithUserInfo() {
    // Use case: An allowed origin with user info throws IllegalArgumentException.
    new OriginChecks(List.of(URI.create("https://user@example.com")));
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void constructor_rejectsURIWithoutHost() {
    // Use case: An allowed origin without a host throws IllegalArgumentException.
    new OriginChecks(List.of(URI.create("https:///path")));
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void constructor_rejectsURIWithoutScheme() {
    // Use case: An allowed origin without a scheme throws IllegalArgumentException.
    new OriginChecks(List.of(URI.create("//example.com")));
  }

  @Test
  public void delete_foreignOrigin_returns403() throws Exception {
    // Use case: A DELETE from a foreign origin is rejected with 403 before it reaches the handler.
    try (var web = new Web()) {
      web.install(new OriginChecks());
      web.delete("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("DELETE", "/x", "Origin", "https://evil.com");
      assertEquals(response.statusCode(), 403);
    }
  }

  @Test
  public void get_foreignOrigin_skipsCheck() throws Exception {
    // Use case: GET is a safe method, so a request from a foreign origin reaches the handler even when an Origin is
    // required.
    try (var web = new Web()) {
      web.install(new OriginChecks(true));
      web.get("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("GET", "/x", "Origin", "https://evil.com");
      assertEquals(response.statusCode(), 201);
    }
  }

  @Test
  public void head_foreignOrigin_skipsCheck() throws Exception {
    // Use case: HEAD is a safe method, so a request from a foreign origin reaches the handler even when an Origin is
    // required.
    try (var web = new Web()) {
      web.install(new OriginChecks(true));
      web.get("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("HEAD", "/x", "Origin", "https://evil.com");
      assertEquals(response.statusCode(), 201);
    }
  }

  @Test
  public void options_foreignOrigin_skipsCheck() throws Exception {
    // Use case: OPTIONS is a safe method, so a request from a foreign origin reaches the handler even when an Origin is
    // required.
    try (var web = new Web()) {
      web.install(new OriginChecks(true));
      web.options("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("OPTIONS", "/x", "Origin", "https://evil.com");
      assertEquals(response.statusCode(), 201);
    }
  }

  @Test
  public void patch_foreignOrigin_returns403() throws Exception {
    // Use case: A PATCH from a foreign origin is rejected with 403.
    try (var web = new Web()) {
      web.install(new OriginChecks());
      web.patch("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("PATCH", "/x", "Origin", "https://evil.com");
      assertEquals(response.statusCode(), 403);
    }
  }

  @Test
  public void post_autoDerive_withXForwardedHost_passesThrough() throws Exception {
    // Use case: Behind a proxy the allowed origin comes from the forwarded host and scheme, so a POST from the public
    // origin passes.
    try (var web = new Web()) {
      web.install(new OriginChecks());
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      // Proxy rewrites Host and scheme; Origin matches the proxy's public origin.
      HttpRequest request = HttpRequest.newBuilder()
                                       .uri(URI.create(BASE_URL + "/x"))
                                       .header("X-Forwarded-Host", "repo.lattejava.org")
                                       .header("X-Forwarded-Proto", "https")
                                       .header("Origin", "https://repo.lattejava.org")
                                       .method("POST", HttpRequest.BodyPublishers.noBody())
                                       .build();
      HttpResponse<String> response = HttpClient.newHttpClient()
                                                .send(request, HttpResponse.BodyHandlers.ofString());
      assertEquals(response.statusCode(), 201);
    }
  }

  @Test
  public void post_foreignOrigin_autoDerive_returns403() throws Exception {
    // Use case: With no configured origins, a POST from an origin other than the request's own is rejected with 403.
    try (var web = new Web()) {
      web.install(new OriginChecks());
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("POST", "/x", "Origin", "https://evil.com");
      assertEquals(response.statusCode(), 403);
    }
  }

  @Test
  public void post_foreignOrigin_explicitList_returns403() throws Exception {
    // Use case: A POST from an origin missing from the explicit allowed list is rejected with 403.
    try (var web = new Web()) {
      web.install(new OriginChecks(List.of(URI.create("https://foo.example.com"))));
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("POST", "/x", "Origin", "https://bar.example.com");
      assertEquals(response.statusCode(), 403);
    }
  }

  @Test
  public void post_malformedOrigin_returns403() throws Exception {
    // Use case: A POST whose Origin can't be parsed as a URL is rejected with 403.
    try (var web = new Web()) {
      web.install(new OriginChecks());
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("POST", "/x", "Origin", "not a url");
      assertEquals(response.statusCode(), 403);
    }
  }

  @Test
  public void post_matchingOrigin_autoDerive_passesThrough() throws Exception {
    // Use case: With no configured origins, a POST from the server's own origin reaches the handler.
    try (var web = new Web()) {
      web.install(new OriginChecks());
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("POST", "/x", "Origin", BASE_URL);
      assertEquals(response.statusCode(), 201);
    }
  }

  @Test
  public void post_matchingOrigin_explicitList_passesThrough() throws Exception {
    // Use case: A POST from any origin on the explicit allowed list reaches the handler.
    try (var web = new Web()) {
      web.install(new OriginChecks(List.of(
          URI.create("https://foo.example.com"),
          URI.create("https://bar.example.com"))));
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> a = sendWithHeader("POST", "/x", "Origin", "https://foo.example.com");
      assertEquals(a.statusCode(), 201);

      HttpResponse<String> b = sendWithHeader("POST", "/x", "Origin", "https://bar.example.com");
      assertEquals(b.statusCode(), 201);
    }
  }

  @Test
  public void post_noOrigin_requireOriginFalse_passesThrough() throws Exception {
    // Use case: With requireOrigin off by default, a POST without an Origin header reaches the handler.
    try (var web = new Web()) {
      web.install(new OriginChecks());
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = send("POST", "/x");
      assertEquals(response.statusCode(), 201);
    }
  }

  @Test
  public void post_noOrigin_requireOriginTrue_returns403() throws Exception {
    // Use case: With requireOrigin on, a POST without an Origin header is rejected with 403.
    try (var web = new Web()) {
      web.install(new OriginChecks(true));
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = send("POST", "/x");
      assertEquals(response.statusCode(), 403);
    }
  }

  @Test
  public void post_normalization_caseAndTrailingSlashAndDefaultPort() throws Exception {
    // Use case: Origins are normalized before comparison, so differences in case, a trailing slash or an explicit
    // default port still match.
    try (var web = new Web()) {
      web.install(new OriginChecks(List.of(URI.create("https://example.com"))));
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      // Trailing slash
      assertEquals(sendWithHeader("POST", "/x", "Origin", "https://example.com/").statusCode(), 201);
      // Uppercase scheme and host
      assertEquals(sendWithHeader("POST", "/x", "Origin", "HTTPS://EXAMPLE.COM").statusCode(), 201);
      // Explicit default port
      assertEquals(sendWithHeader("POST", "/x", "Origin", "https://example.com:443").statusCode(), 201);
    }
  }

  @DataProvider
  public Object[][] originComparisons() {
    List<URI> https = List.of(URI.create("https://app.example.com"));
    List<URI> httpDefaultPort = List.of(URI.create("http://app.example.com:80"));
    return new Object[][]{
        // Allowed origin derived from the request's own base URL
        {null, "http://localhost:" + (PORT + 1), 403},
        {null, "https://localhost:" + PORT, 403},
        {null, "http://localhost", 403},
        {null, "http://127.0.0.1:" + PORT, 403},
        {null, "http://localhost.evil.com:" + PORT, 403},
        // Explicit allowed list
        {https, "http://app.example.com", 403},
        {https, "https://app.example.com:8443", 403},
        {https, "https://api.app.example.com", 403},
        {httpDefaultPort, "http://app.example.com", 201},
        {httpDefaultPort, "http://app.example.com:8080", 403},
    };
  }

  @Test(dataProvider = "originComparisons")
  public void post_originComparedBySchemeHostAndPort(List<URI> allowedOrigins, String origin, int expectedStatus)
      throws Exception {
    // Use case: An unsafe request reaches the handler only when its origin equals an allowed origin in scheme, host
    // and port once case and default ports are canonicalized, and any other difference is rejected with 403.
    try (var web = new Web()) {
      web.install(allowedOrigins == null ? new OriginChecks() : new OriginChecks(allowedOrigins));
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("POST", "/x", "Origin", origin);
      assertEquals(response.statusCode(), expectedStatus);
    }
  }

  @Test
  public void post_originNullLiteral_returns403() throws Exception {
    // Use case: The literal null Origin that browsers send for opaque origins is rejected with 403.
    try (var web = new Web()) {
      web.install(new OriginChecks());
      web.post("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("POST", "/x", "Origin", "null");
      assertEquals(response.statusCode(), 403);
    }
  }

  @Test
  public void put_foreignOrigin_returns403() throws Exception {
    // Use case: A PUT from a foreign origin is rejected with 403.
    try (var web = new Web()) {
      web.install(new OriginChecks());
      web.put("/x", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = sendWithHeader("PUT", "/x", "Origin", "https://evil.com");
      assertEquals(response.statusCode(), 403);
    }
  }

  private HttpResponse<String> sendWithHeader(String method, String path, String name, String value) throws Exception {
    HttpRequest request = HttpRequest.newBuilder()
                                     .uri(URI.create(BASE_URL + path))
                                     .header(name, value)
                                     .method(method, HttpRequest.BodyPublishers.noBody())
                                     .build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
  }
}
