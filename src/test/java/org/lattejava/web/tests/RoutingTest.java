/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests;

import module java.base;
import module java.net.http;
import module org.lattejava.web;
import module org.testng;

import static org.testng.Assert.*;

public class RoutingTest extends BaseWebTest {

  @Test
  public void delete() throws Exception {
    // Use case: A route registered with delete() answers a DELETE request with the handler's status.
    try (var web = new Web()) {
      web.delete("/test", (_, res) -> res.setStatus(204));
      web.start(PORT);

      HttpResponse<String> response = send("DELETE", "/test");
      assertEquals(response.statusCode(), 204);
    }
  }

  @Test
  public void get() throws Exception {
    // Use case: A route registered with get() answers a GET request with the handler's status.
    try (var web = new Web()) {
      web.get("/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/test");
      assertEquals(response.statusCode(), 200);
    }
  }

  @Test
  public void options() throws Exception {
    // Use case: A route registered with options() answers an OPTIONS request with the handler's status.
    try (var web = new Web()) {
      web.options("/test", (_, res) -> res.setStatus(206));
      web.start(PORT);

      HttpResponse<String> response = send("OPTIONS", "/test");
      assertEquals(response.statusCode(), 206);
    }
  }

  @Test
  public void patch() throws Exception {
    // Use case: A route registered with patch() answers a PATCH request with the handler's status.
    try (var web = new Web()) {
      web.patch("/test", (_, res) -> res.setStatus(203));
      web.start(PORT);

      HttpResponse<String> response = send("PATCH", "/test");
      assertEquals(response.statusCode(), 203);
    }
  }

  @Test
  public void post() throws Exception {
    // Use case: A route registered with post() answers a POST request with the handler's status.
    try (var web = new Web()) {
      web.post("/test", (_, res) -> res.setStatus(201));
      web.start(PORT);

      HttpResponse<String> response = send("POST", "/test");
      assertEquals(response.statusCode(), 201);
    }
  }

  @Test
  public void prefix() throws Exception {
    // Use case: A route registered inside prefix() is served under the prefix path.
    try (var web = new Web()) {
      web.prefix("/api", r -> r.get("/users", (_, res) -> res.setStatus(200)));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/api/users");
      assertEquals(response.statusCode(), 200);
    }
  }

  @Test
  public void prefix_chaining() throws Exception {
    // Use case: prefix() returns the parent Web, so a route chained after it is registered without the prefix.
    try (var web = new Web()) {
      web.prefix("/api", r -> r.get("/users", (_, res) -> res.setStatus(200))).get("/health", (_, res) -> res.setStatus(204));
      web.start(PORT);

      // Verify the prefixed route
      HttpResponse<String> response1 = send("GET", "/api/users");
      assertEquals(response1.statusCode(), 200);

      // Verify the chained route is NOT prefixed
      HttpResponse<String> response2 = send("GET", "/health");
      assertEquals(response2.statusCode(), 204);
    }
  }

  @Test
  public void prefix_nested() throws Exception {
    // Use case: Nested prefixes combine, so a route is served under both prefix paths in order.
    try (var web = new Web()) {
      web.prefix("/api", r -> r.prefix("/admin", r2 -> r2.get("/stats", (_, res) -> res.setStatus(200))));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/api/admin/stats");
      assertEquals(response.statusCode(), 200);
    }
  }

  @Test
  public void prefix_withPathParams() throws Exception {
    // Use case: A path parameter in a prefixed route is captured into the request attributes.
    try (var web = new Web()) {
      web.prefix("/api", r -> r.get("/users/{id}", (req, res) -> {
        res.setStatus(200);
        res.setHeader("X-User-Id", (String) req.getAttribute("id"));
      }));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/api/users/42");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-User-Id").orElse(""), "42");
    }
  }

  @Test
  public void put() throws Exception {
    // Use case: A route registered with put() answers a PUT request with the handler's status.
    try (var web = new Web()) {
      web.put("/test", (_, res) -> res.setStatus(202));
      web.start(PORT);

      HttpResponse<String> response = send("PUT", "/test");
      assertEquals(response.statusCode(), 202);
    }
  }

  @Test
  public void route_404_hasEmptyBody() throws Exception {
    // Use case: A request for an unrouted path returns 404 with an empty body and a zero Content-Length.
    try (var web = new Web()) {
      web.get("/exists", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/missing");
      assertEquals(response.statusCode(), 404);
      assertEquals(response.body(), "");
      assertEquals(response.headers().firstValue("Content-Length").orElse(null), "0");
    }
  }

  @Test
  public void route_405_aggregatesAllowedMethods() throws Exception {
    // Use case: A wrong-method request to a path with several separately registered methods returns 405 with an Allow
    // header listing them in registration order, then HEAD because the path has a GET route.
    try (var web = new Web()) {
      web.get("/resource", (_, res) -> res.setStatus(200));
      web.put("/resource", (_, res) -> res.setStatus(200));
      web.delete("/resource", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("POST", "/resource");
      assertEquals(response.statusCode(), 405);
      assertEquals(response.headers().firstValue("Allow").orElse(""), "GET, PUT, DELETE, HEAD");
    }
  }

  @Test
  public void route_405_hasEmptyBody() throws Exception {
    // Use case: A wrong-method request to a registered path returns 405 with an empty body and a zero Content-Length.
    try (var web = new Web()) {
      web.get("/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("POST", "/test");
      assertEquals(response.statusCode(), 405);
      assertEquals(response.body(), "");
      assertEquals(response.headers().firstValue("Content-Length").orElse(null), "0");
    }
  }

  @Test
  public void route_backtrackingFromStaticDeadEnd() throws Exception {
    // Use case: When a static branch matches a segment but dead-ends later, the matcher backtracks to the param branch
    // and captures the segment.
    try (var web = new Web()) {
      web.get("/users/{id}/posts", (req, res) -> {
        res.setStatus(200);
        res.setHeader("X-Id", (String) req.getAttribute("id"));
      });
      web.get("/users/new/profile", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/users/new/posts");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-Id").orElse(""), "new");
    }
  }

  @Test
  public void route_bothBranchesMethodMismatch_aggregatesAllow() throws Exception {
    // Use case: When a request path matches both a static and a param route but neither method, the response is 405
    // with an Allow header listing both branches' methods, static branch first. HEAD follows the GET route's branch.
    try (var web = new Web()) {
      web.get("/users/new", (_, res) -> res.setStatus(200));
      web.delete("/users/{id}", (_, res) -> res.setStatus(204));
      web.start(PORT);

      HttpResponse<String> response = send("POST", "/users/new");
      assertEquals(response.statusCode(), 405);
      String allow = response.headers().firstValue("Allow").orElse("");
      // The static branch's methods come before the param branch's
      assertEquals(allow, "GET, HEAD, DELETE");
    }
  }

  @Test
  public void route_consecutiveSlashes() throws Exception {
    // Use case: A path spec with an empty segment from consecutive slashes matches a request for the same path.
    try (var web = new Web()) {
      web.get("/foo//bar", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/foo//bar");
      assertEquals(response.statusCode(), 200);
    }
  }

  @Test
  public void route_consecutiveSlashes_doNotMatchNormalizedPath() throws Exception {
    // Use case: Consecutive slashes aren't normalized, so a request for the collapsed path doesn't match a route with
    // an empty segment and returns 404.
    try (var web = new Web()) {
      web.get("/foo//bar", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/foo/bar");
      assertEquals(response.statusCode(), 404);
    }
  }

  @Test
  public void route_duplicateMethodInList_isDeduplicated() throws Exception {
    // Use case: Duplicate methods passed to route(), regardless of case, collapse into a single registration and the
    // route still answers.
    try (var web = new Web()) {
      web.route(java.util.List.of("GET", "GET", "get"), "/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/test");
      assertEquals(response.statusCode(), 200);
    }
  }

  @Test
  public void route_encodedRequestPath_notDecodedBeforeMatching() throws Exception {
    // Use case: Request paths aren't decoded before matching, so a request whose path equals a literal route only after
    // decoding returns 404.
    try (var web = new Web()) {
      web.get("/hello", (_, res) -> res.setStatus(200));
      web.start(PORT);

      // The last character is percent-encoded, so the path decodes to the route's path.
      HttpResponse<String> response = send("GET", "/hell%6F");
      assertEquals(response.statusCode(), 404);
    }
  }

  @Test
  public void route_head_explicitRouteWinsOverGet() throws Exception {
    // Use case: A path's own HEAD route serves HEAD requests instead of its GET route, whichever was registered first,
    // and GET requests still reach the GET route.
    try (var web = new Web()) {
      Handler get = (_, res) -> res.setHeader("X-Handler", "get");
      Handler head = (_, res) -> res.setHeader("X-Handler", "head");
      web.get("/get-first", get);
      web.route(List.of("HEAD"), "/get-first", head);
      web.route(List.of("HEAD"), "/head-first", head);
      web.get("/head-first", get);
      web.start(PORT);

      for (String path : List.of("/get-first", "/head-first")) {
        assertEquals(send("HEAD", path).headers().firstValue("X-Handler").orElse(null), "head", path);
        assertEquals(send("GET", path).headers().firstValue("X-Handler").orElse(null), "get", path);
      }
    }
  }

  @Test
  public void route_head_noGetRoute_returns405Or404() throws Exception {
    // Use case: HEAD is only served by a GET route. A path with routes for other methods returns 405 with an Allow
    // header that doesn't list HEAD, and a path with no routes returns 404.
    try (var web = new Web()) {
      web.post("/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("HEAD", "/test");
      assertEquals(response.statusCode(), 405);
      assertEquals(response.headers().firstValue("Allow").orElse(""), "POST");

      assertEquals(send("HEAD", "/missing").statusCode(), 404);
    }
  }

  @Test
  public void route_head_servedByGetRoute() throws Exception {
    // Use case: A HEAD request for a path with a GET route and no HEAD route runs the GET handler. The handler sees
    // the HEAD method, and its status and headers are returned without the body.
    try (var web = new Web()) {
      web.get("/test", (req, res) -> {
        res.setStatus(201);
        res.setHeader("X-Method", req.getMethod().name());
        res.getWriter().write("body");
      });
      web.start(PORT);

      HttpResponse<String> response = send("HEAD", "/test");
      assertEquals(response.statusCode(), 201);
      assertEquals(response.headers().firstValue("X-Method").orElse(null), "HEAD");
      assertEquals(response.body(), "");
    }
  }

  @Test
  public void route_literalBeatsParam() throws Exception {
    // Use case: A literal segment wins over a param segment for the same path regardless of registration order.
    try (var web = new Web()) {
      web.get("/users/{id}", (_, res) -> {
        res.setStatus(200);
        res.setHeader("X-Match", "param");
      });
      web.get("/users/new", (_, res) -> {
        res.setStatus(200);
        res.setHeader("X-Match", "literal");
      });
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/users/new");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-Match").orElse(""), "literal");
    }
  }

  @Test
  public void route_literalMethodMismatch_fallsThroughToParam() throws Exception {
    // Use case: When a literal route matches the path but not the method, matching falls through to a param route that
    // has the method and captures the segment.
    try (var web = new Web()) {
      web.get("/users/new", (_, res) -> {
        res.setStatus(200);
        res.setHeader("X-Match", "literal");
      });
      web.post("/users/{id}", (req, res) -> {
        res.setStatus(201);
        res.setHeader("X-Match", "param");
        res.setHeader("X-Id", (String) req.getAttribute("id"));
      });
      web.start(PORT);

      HttpResponse<String> response = send("POST", "/users/new");
      assertEquals(response.statusCode(), 201);
      assertEquals(response.headers().firstValue("X-Match").orElse(null), "param");
      assertEquals(response.headers().firstValue("X-Id").orElse(null), "new");
    }
  }

  @Test
  public void route_lowercaseRequestMethod_returns405() throws Exception {
    // Use case: Request methods are case-sensitive, so a lowercase method doesn't reach the uppercase route. It gets a
    // 405 like any other method the path has no route for.
    try (var web = new Web()) {
      web.get("/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("get", "/test");
      assertEquals(response.statusCode(), 405);
      assertEquals(response.headers().firstValue("Allow").orElse(""), "GET, HEAD");
    }
  }

  @Test
  public void route_matchesMethod() throws Exception {
    // Use case: A route registered through route() answers a request with a listed method.
    try (var web = new Web()) {
      web.route(List.of("GET"), "/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/test");
      assertEquals(response.statusCode(), 200);
    }
  }

  @Test
  public void route_maxSegments_deeperPathIsNotFound() throws Exception {
    // Use case: A request path at the segment limit matches its route, and one segment deeper returns 404 even when a
    // route for it is registered.
    String atLimit = "/a".repeat(256);
    String overLimit = atLimit + "/a";
    try (var web = new Web()) {
      web.get(atLimit, (_, res) -> res.setStatus(200));
      web.get(overLimit, (_, res) -> res.setStatus(200));
      web.start(PORT);

      assertEquals(send("GET", atLimit).statusCode(), 200);
      assertEquals(send("GET", overLimit).statusCode(), 404);
    }
  }

  @Test
  public void route_methodsAreUpperCased() throws Exception {
    // Use case: Lowercase method names passed to route() are upper-cased at registration, so real requests still match.
    try (var web = new Web()) {
      web.route(List.of("get"), "/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/test");
      assertEquals(response.statusCode(), 200);
    }
  }

  @Test
  public void route_multipleMethodsOnSameRoute() throws Exception {
    // Use case: A single route() call with several methods registers the handler for each of them.
    try (var web = new Web()) {
      web.route(List.of("GET", "POST"), "/form", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response1 = send("GET", "/form");
      assertEquals(response1.statusCode(), 200);

      HttpResponse<String> response2 = send("POST", "/form");
      assertEquals(response2.statusCode(), 200);
    }
  }

  @Test
  public void route_noPathMatch_returns404() throws Exception {
    // Use case: A request for a path that no route() registration matches returns 404.
    try (var web = new Web()) {
      web.route(List.of("GET"), "/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/other");
      assertEquals(response.statusCode(), 404);
    }
  }

  @Test
  public void route_pathParameter() throws Exception {
    // Use case: A parameter segment registered through route() captures the request segment as a request attribute.
    try (var web = new Web()) {
      web.route(List.of("GET"), "/users/{id}", (req, res) -> {
        res.setStatus(200);
        res.setHeader("X-User-Id", (String) req.getAttribute("id"));
      });
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/users/42");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-User-Id").orElse(""), "42");
    }
  }

  @Test
  public void route_pathParameter_emptySegmentDoesNotMatch() throws Exception {
    // Use case: A parameter never captures an empty segment, so a request that ends where the parameter would start
    // returns 404 and the handler doesn't run.
    try (var web = new Web()) {
      web.get("/users/{id}", (_, res) -> res.setStatus(200));
      web.start(PORT);

      assertEquals(send("GET", "/users/").statusCode(), 404);
      assertEquals(send("GET", "/users//").statusCode(), 404);
    }
  }

  @Test
  public void route_pathParameter_capturesEncodedValueVerbatim() throws Exception {
    // Use case: A percent-encoded parameter segment is captured as-is, leaving decoding to the application.
    try (var web = new Web()) {
      web.get("/users/{id}", (req, res) -> {
        res.setStatus(200);
        res.setHeader("X-Captured-Id", (String) req.getAttribute("id"));
      });
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/users/john%20doe");
      assertEquals(response.statusCode(), 200);
      // Captured in its raw encoded form
      assertEquals(response.headers().firstValue("X-Captured-Id").orElse(null), "john%20doe");
    }
  }

  @Test
  public void route_rootPath() throws Exception {
    // Use case: A route registered at the root path answers a request for it.
    try (var web = new Web()) {
      web.get("/", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/");
      assertEquals(response.statusCode(), 200);
    }
  }

  @Test
  public void route_trailingSlashDistinct_bothRegistered() throws Exception {
    // Use case: Paths with and without a trailing slash are separate routes, and each request reaches its own handler.
    try (var web = new Web()) {
      web.get("/foo", (_, res) -> {
        res.setStatus(200);
        res.setHeader("X-Match", "no-slash");
      });
      web.get("/foo/", (_, res) -> {
        res.setStatus(200);
        res.setHeader("X-Match", "with-slash");
      });
      web.start(PORT);

      // The path without a trailing slash reaches its own handler
      HttpResponse<String> response1 = send("GET", "/foo");
      assertEquals(response1.statusCode(), 200);
      assertEquals(response1.headers().firstValue("X-Match").orElse(null), "no-slash");

      // The path with a trailing slash reaches its own handler
      HttpResponse<String> response2 = send("GET", "/foo/");
      assertEquals(response2.statusCode(), 200);
      assertEquals(response2.headers().firstValue("X-Match").orElse(null), "with-slash");
    }
  }

  @Test
  public void route_trailingSlashDistinct_withSlashMatches() throws Exception {
    // Use case: With only the trailing-slash route registered, a request with the trailing slash reaches its handler.
    try (var web = new Web()) {
      web.get("/foo/", (_, res) -> {
        res.setStatus(200);
        res.setHeader("X-Match", "with-slash");
      });
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/foo/");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-Match").orElse(null), "with-slash");
    }
  }

  @Test
  public void route_trailingSlashDistinct_withoutSlashReturns404() throws Exception {
    // Use case: With only the trailing-slash route registered, a request without the trailing slash returns 404.
    try (var web = new Web()) {
      web.get("/foo/", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/foo");
      assertEquals(response.statusCode(), 404);
    }
  }

  @Test
  public void route_validComplexPath_succeeds() throws Exception {
    // Use case: A path spec mixing hyphens, tildes and several parameters matches and captures each parameter.
    try (var web = new Web()) {
      web.get("/api-v1/~bob/posts/{postId}/comments/{commentId}", (req, res) -> {
        res.setStatus(200);
        res.setHeader("X-Post", (String) req.getAttribute("postId"));
        res.setHeader("X-Comment", (String) req.getAttribute("commentId"));
      });
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/api-v1/~bob/posts/42/comments/99");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-Post").orElse(""), "42");
      assertEquals(response.headers().firstValue("X-Comment").orElse(""), "99");
    }
  }

  @Test
  public void route_validSubDelims_succeeds() throws Exception {
    // Use case: RFC 3986 sub-delimiters are legal in a literal segment, and a request for that path matches.
    try (var web = new Web()) {
      web.get("/path$with&sub-delims", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/path$with&sub-delims");
      assertEquals(response.statusCode(), 200);
    }
  }

  @Test
  public void route_wrongMethod_returns405() throws Exception {
    // Use case: A request with a method not registered through route() returns 405 with an Allow header listing the
    // registered method, and HEAD because the registered method is GET.
    try (var web = new Web()) {
      web.route(List.of("GET"), "/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("POST", "/test");
      assertEquals(response.statusCode(), 405);
      assertEquals(response.headers().firstValue("Allow").orElse(""), "GET, HEAD");
    }
  }
}
