/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.middleware;

import module java.base;
import module java.net.http;
import module org.lattejava.web;
import module org.testng;
import java.nio.file.Files;

import org.lattejava.web.tests.*;

import static org.testng.Assert.*;

/**
 * Tests the StaticResources middleware against the files under {@code src/test/projects/static-resources}.
 */
public class StaticResourcesTest extends BaseWebTest {
  private static final DateTimeFormatter HTTP_DATE =
      DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
  private static final Path PROJECT_DIR = Path.of("src/test/projects/static-resources");

  // Helper: parse an HTTP-date header value into an Instant (server uses RFC 1123 format).
  private static Instant parseHTTPDate(String value) {
    return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
  }

  @Test
  public void baseDir_afterStart_throws() {
    // Use case: Calling baseDir after the server starts throws IllegalStateException.
    try (var web = new Web()) {
      web.get("/x", (_, res) -> res.setStatus(200));
      web.start(PORT);
      try {
        web.baseDir(PROJECT_DIR);
        org.testng.Assert.fail("Expected IllegalStateException");
      } catch (IllegalStateException expected) {
        // expected
      }
    }
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void constructor_rejectsPrefixWithTrailingSlash() {
    // Use case: A URL prefix ending in a slash throws IllegalArgumentException.
    new StaticResources("/assets/");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void constructor_rejectsPrefixWithoutLeadingSlash() {
    // Use case: A URL prefix without a leading slash throws IllegalArgumentException.
    new StaticResources("assets");
  }

  @Test
  public void doesNotMatchPrefixWithoutSlashBoundary() throws Exception {
    // Use case: The prefix matches only at a slash boundary, so a path that merely starts with it falls through to its
    // route.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets");
      web.get("/assetsX", (_, res) -> res.setStatus(203));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/assetsX");
      assertEquals(response.statusCode(), 203);
    }
  }

  @Test
  public void explicitSubdirectoryMapping() throws Exception {
    // Use case: A URL prefix mapped to a differently named subdirectory serves files from that subdirectory.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/public", "assets").start(PORT);

      Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
      HttpResponse<String> response = send("GET", "/public/app.css");
      Instant end = Instant.now().truncatedTo(ChronoUnit.SECONDS);

      assertStaticResourceHeaders(response, PROJECT_DIR.resolve("assets/app.css"), "text/css", start, end);
      assertEquals(response.body(), "body { color: red; }\n");
    }
  }

  @Test
  public void fallsThrough_forPathsOutsidePrefix() throws Exception {
    // Use case: A request outside the prefix passes down the chain to its route.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets");
      web.get("/api/foo", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/api/foo");
      assertEquals(response.statusCode(), 201);
    }
  }

  @Test
  public void filter_canBlockRequest() throws Exception {
    // Use case: A filter decides which files are served, and a request it blocks falls through to the route.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR);
      web.install(new StaticResources("/assets", "assets", Duration.ofDays(7),
          (uri, _) -> !uri.endsWith(".js")));
      web.get("/assets/app.js", (_, res) -> res.setStatus(202)); // fall-through target
      web.start(PORT);

      // Filter allows CSS → served
      Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
      HttpResponse<String> css = send("GET", "/assets/app.css");
      Instant end = Instant.now().truncatedTo(ChronoUnit.SECONDS);
      assertStaticResourceHeaders(css, PROJECT_DIR.resolve("assets/app.css"), "text/css", start, end);

      // Filter blocks JS → falls through to the route
      HttpResponse<String> js = send("GET", "/assets/app.js");
      assertEquals(js.statusCode(), 202);
    }
  }

  @Test
  public void head_returnsHeadersWithoutBody() throws Exception {
    // Use case: A HEAD for a static file returns the same headers as a GET and an empty body.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets").start(PORT);

      Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
      HttpResponse<String> response = send("HEAD", "/assets/app.css");
      Instant end = Instant.now().truncatedTo(ChronoUnit.SECONDS);

      assertStaticResourceHeaders(response, PROJECT_DIR.resolve("assets/app.css"), "text/css", start, end);
      assertEquals(response.body(), "");
    }
  }

  @Test
  public void nameWithNUL_returns404() throws Exception {
    // Use case: A percent-encoded name that decodes to a character no file name can hold returns 404 instead of
    // failing the request.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets").start(PORT);

      HttpResponse<String> response = send("GET", "/assets/app%00.css");
      assertEquals(response.statusCode(), 404);
      assertEquals(response.body(), "");
    }
  }

  @Test
  public void preventsPathTraversal() throws Exception {
    // Use case: A request that climbs out of the base directory with dot segments returns 404, even when the target
    // file exists.
    Path license = PROJECT_DIR.resolve("../../../../LICENSE");
    assertTrue(Files.exists(license), "Test assumes the repository LICENSE exists at [" + license + "]");
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets").start(PORT);

      // Request that attempts to traverse up out of <baseDir>/assets
      HttpResponse<String> response = send("GET", "/assets/../../../../../LICENSE");
      // HTTPContext.resolve() returns null for escapes → 404
      assertEquals(response.statusCode(), 404);
    }
  }

  @Test
  public void preventsPathTraversal_intoSiblingDirectory() throws Exception {
    // Use case: A request that uses dot segments to leave the static subdirectory for a sibling directory under the
    // base directory returns 404, including when the sibling is served by another mount behind middleware.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets");
      web.prefix("/private", p -> p.install((_, res, _) -> res.setStatus(401), new StaticResources("/private")));
      web.start(PORT);

      // The sibling file exists and its own mount is closed
      assertTrue(Files.isRegularFile(PROJECT_DIR.resolve("private/report.txt")));
      assertEquals(send("GET", "/private/report.txt").statusCode(), 401);

      HttpResponse<String> response = send("GET", "/assets/../private/report.txt");
      assertEquals(response.statusCode(), 404);
      assertEquals(response.body(), "");

      // Dot segments that stay inside the subdirectory still resolve
      assertEquals(send("GET", "/assets/sub/../app.css").statusCode(), 200);
    }
  }

  @DataProvider
  public Object[][] encodedTraversals() {
    return new Object[][]{
        {"/assets/%2e%2e/private/report.txt"},
        {"/assets/%2E%2E/private/report.txt"},
        {"/assets/..%2fprivate%2freport.txt"},
        {"/assets/%2e%2e%2fprivate%2freport.txt"},
        {"/assets/%252e%252e/private/report.txt"},
    };
  }

  @Test(dataProvider = "encodedTraversals")
  public void preventsPathTraversal_percentEncoded(String path) throws Exception {
    // Use case: Percent-encoded dot segments and slashes are not decoded into a traversal, so a request that would
    // escape the static subdirectory after decoding returns 404.
    assertTrue(Files.isRegularFile(PROJECT_DIR.resolve("private/report.txt")));
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets").start(PORT);

      HttpResponse<String> response = send("GET", path);
      assertEquals(response.statusCode(), 404);
      assertEquals(response.body(), "");
    }
  }

  @Test
  public void rootMount_missingFileFallsThroughToRoutes() throws Exception {
    // Use case: Mounted at the root, a path with no file behind it reaches the routes, and returns 404 only when no
    // route matches either.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/");
      web.get("/api/users", (_, res) -> {
        res.setStatus(200);
        res.getWriter().write("users");
      });
      web.start(PORT);

      // A route with no file behind it runs
      HttpResponse<String> routed = send("GET", "/api/users");
      assertEquals(routed.statusCode(), 200);
      assertEquals(routed.body(), "users");

      // A file is still served
      assertEquals(send("GET", "/assets/app.css").statusCode(), 200);

      // Neither a file nor a route
      assertEquals(send("GET", "/missing.txt").statusCode(), 404);
    }
  }

  @Test
  public void rootMount_servesFilesAndBlocksTraversal() throws Exception {
    // Use case: Mounted at the root, files anywhere under the base directory are served, while dot-segment traversal
    // and a path that names an absolute file outside it return 404.
    Path license = PROJECT_DIR.resolve("../../../../LICENSE");
    assertTrue(Files.exists(license), "Test assumes the repository LICENSE exists at [" + license + "]");
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/").start(PORT);

      // A file in a subdirectory of the base directory is served
      HttpResponse<String> served = send("GET", "/private/report.txt");
      assertEquals(served.statusCode(), 200);
      assertEquals(served.body(), Files.readString(PROJECT_DIR.resolve("private/report.txt")));

      // Escapes are rejected
      assertEquals(send("GET", "/../../../../LICENSE").statusCode(), 404);
      assertEquals(send("GET", "/" + license.toAbsolutePath().normalize()).statusCode(), 404);
    }
  }

  @Test
  public void returns304_onIfModifiedSinceAtOrAfterMtime() throws Exception {
    // Use case: Revalidating with If-Modified-Since equal to the file's Last-Modified returns 304 with an empty body.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets").start(PORT);

      // The first request returns the file and its Last-Modified.
      Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
      HttpResponse<String> first = send("GET", "/assets/app.css");
      Instant end = Instant.now().truncatedTo(ChronoUnit.SECONDS);

      assertStaticResourceHeaders(first, PROJECT_DIR.resolve("assets/app.css"), "text/css", start, end);

      // Second request with If-Modified-Since equal to Last-Modified → 304
      String lastModified = first.headers().firstValue("Last-Modified").orElseThrow();
      HttpResponse<String> second = sendWithHeader("GET", "/assets/app.css", "If-Modified-Since", lastModified);
      assertEquals(second.statusCode(), 304);
      assertEquals(second.body(), "");
    }
  }

  @Test
  public void returns404_forMissingFile() throws Exception {
    // Use case: A request under the prefix for a missing file returns 404.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets").start(PORT);

      HttpResponse<String> response = send("GET", "/assets/does-not-exist");
      assertEquals(response.statusCode(), 404);
    }
  }

  @Test
  public void serves200_onIfModifiedSinceBeforeMtime() throws Exception {
    // Use case: An If-Modified-Since older than the file's modification time returns the full file with 200.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets").start(PORT);

      // Well before any checkout of the project files
      String before = HTTP_DATE.format(ZonedDateTime.of(2000, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));

      Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
      HttpResponse<String> response = sendWithHeader("GET", "/assets/app.css", "If-Modified-Since", before);
      Instant end = Instant.now().truncatedTo(ChronoUnit.SECONDS);

      assertStaticResourceHeaders(response, PROJECT_DIR.resolve("assets/app.css"), "text/css", start, end);
    }
  }

  @Test
  public void servesNestedFile() throws Exception {
    // Use case: A file in a subdirectory under the prefix is served with its content and the static resource headers.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets").start(PORT);

      Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
      HttpResponse<String> response = send("GET", "/assets/sub/nested.txt");
      Instant end = Instant.now().truncatedTo(ChronoUnit.SECONDS);

      assertStaticResourceHeaders(response, PROJECT_DIR.resolve("assets/sub/nested.txt"), "text/plain", start, end);
      assertEquals(response.body(), "nested file\n");
    }
  }

  @DataProvider
  public Object[][] encodedFileNames() {
    return new Object[][]{
        {"my file.txt", "my%20file.txt"},
        {"caf\u00e9.txt", "caf%C3%A9.txt"},
        {"c++.txt", "c++.txt"},
        {"c++.txt", "c%2B%2B.txt"},
    };
  }

  @Test(dataProvider = "encodedFileNames")
  public void servesFileWhoseNameIsPercentEncoded(String fileName, String requestName) throws Exception {
    // Use case: A file whose name a browser percent-encodes is served under its decoded name, and a plus sign stays a
    // plus sign rather than becoming a space.
    Path baseDir = Files.createTempDirectory("static-resources");
    Path file = Files.createDirectories(baseDir.resolve("assets")).resolve(fileName);
    Files.writeString(file, "contents of " + fileName);
    try (var web = new Web()) {
      web.baseDir(baseDir).files("/assets").start(PORT);

      HttpResponse<String> response = send("GET", "/assets/" + requestName);
      assertEquals(response.statusCode(), 200);
      assertEquals(response.body(), "contents of " + fileName);
    }
  }

  @Test
  public void serves_fileUnderPrefix() throws Exception {
    // Use case: A file under the prefix is served from the matching directory with its content and the static resource
    // headers.
    try (var web = new Web()) {
      web.baseDir(PROJECT_DIR).files("/assets").start(PORT);

      Instant start = Instant.now().truncatedTo(ChronoUnit.SECONDS);
      HttpResponse<String> response = send("GET", "/assets/app.css");
      Instant end = Instant.now().truncatedTo(ChronoUnit.SECONDS);

      assertStaticResourceHeaders(response, PROJECT_DIR.resolve("assets/app.css"), "text/css", start, end);
      assertEquals(response.body(), "body { color: red; }\n");
    }
  }

  // Helper: assert status 200 and all content/cache headers for a static resource response.
  // requestStart/requestEnd bracket the HTTP call and define the acceptable window for the Date header.
  private void assertStaticResourceHeaders(HttpResponse<String> response, Path file, String expectedContentType,
                                           Instant requestStart, Instant requestEnd) throws IOException {
    Instant fileMtime = Files.getLastModifiedTime(file).toInstant().truncatedTo(ChronoUnit.SECONDS);

    assertEquals(response.statusCode(), 200);
    assertEquals(response.headers().firstValue("Content-Type").orElse(null), expectedContentType);
    assertEquals(response.headers().firstValue("Content-Length").orElse(null), String.valueOf(Files.size(file)));
    assertEquals(response.headers().firstValue("Cache-Control").orElse(null),
        "public, max-age=" + Duration.ofDays(7).toSeconds());
    assertEquals(parseHTTPDate(response.headers().firstValue("Last-Modified").orElseThrow()), fileMtime);

    Instant date = parseHTTPDate(response.headers().firstValue("Date").orElseThrow());
    assertTrue(!date.isBefore(requestStart) && !date.isAfter(requestEnd),
        "Date [" + date + "] not in [" + requestStart + ", " + requestEnd + "]");
    assertEquals(parseHTTPDate(response.headers().firstValue("Expires").orElseThrow()),
        date.plus(Duration.ofDays(7)));
  }

  // Helper: send with a custom header
  private HttpResponse<String> sendWithHeader(String method, String path, String name, String value) throws Exception {
    var request = java.net.http.HttpRequest.newBuilder()
                                           .uri(java.net.URI.create(BASE_URL + path))
                                           .header(name, value)
                                           .method(method, java.net.http.HttpRequest.BodyPublishers.noBody())
                                           .build();
    return java.net.http.HttpClient.newHttpClient().send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
  }
}
