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

@SuppressWarnings("EmptyTryBlock")
public class BodyHandlingTest extends BaseWebTest {

  // Helper: a BodySupplier that reads the raw bytes as a UTF-8 String
  private static final BodySupplier<String> STRING_SUPPLIER =
      (req, _) -> new String(req.getBodyBytes(), StandardCharsets.UTF_8);

  @Test
  public void body_bodyVerbsHaveOverload() throws Exception {
    // Use case: Body-handler overloads exist for POST, PUT, and PATCH, the verbs RFC 9110 expects to carry a body, and
    // each route hands the parsed body to its handler.
    try (var web = new Web()) {
      BodyHandler<String> h = (req, res, body) -> {
        res.setStatus(200);
        res.setHeader("X-Method", req.getMethod().name());
        res.setHeader("X-Body", body);
      };
      web.post("/b", h, STRING_SUPPLIER);
      web.put("/c", h, STRING_SUPPLIER);
      web.patch("/e", h, STRING_SUPPLIER);
      web.start(PORT);

      for (var entry : List.of(List.of("POST", "/b"), List.of("PUT", "/c"), List.of("PATCH", "/e"))) {
        HttpResponse<String> response = sendWithBody(entry.get(0), entry.get(1), "x");
        assertEquals(response.statusCode(), 200, "Status for [" + entry.get(0) + "]");
        assertEquals(response.headers().firstValue("X-Method").orElse(null), entry.get(0));
        assertEquals(response.headers().firstValue("X-Body").orElse(null), "x", "Body for [" + entry.get(0) + "]");
      }
    }
  }

  @Test
  public void body_handlerReceivesParsedBody() throws Exception {
    // Use case: The value the BodySupplier returns reaches the BodyHandler as its body argument.
    try (var web = new Web()) {
      BodyHandler<String> handler = (_, res, body) -> {
        res.setStatus(200);
        res.setHeader("X-Body-Length", String.valueOf(body.length()));
        res.setHeader("X-Body-Content", body);
      };

      web.post("/echo", handler, STRING_SUPPLIER);
      web.start(PORT);

      HttpResponse<String> response = sendWithBody("POST", "/echo", "hello world");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-Body-Length").orElse(null), "11");
      assertEquals(response.headers().firstValue("X-Body-Content").orElse(null), "hello world");
    }
  }

  @Test
  public void body_middlewareRunsBeforeSupplier() throws Exception {
    // Use case: Middleware runs before the supplier parses the body, and the handler runs last with the parsed body.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.post("/traced",
          (_, res, body) -> {
            order.add("handler:" + body);
            res.setStatus(200);
          },
          (req, _) -> {
            order.add("supplier");
            return new String(req.getBodyBytes(), StandardCharsets.UTF_8);
          },
          (req, res, chain) -> {
            order.add("middleware");
            chain.next(req, res);
          }
      );
      web.start(PORT);

      sendWithBody("POST", "/traced", "payload");
      assertEquals(order, List.of("middleware", "supplier", "handler:payload"));
    }
  }

  @Test(expectedExceptions = NullPointerException.class)
  public void body_nullHandler_throws() {
    // Use case: Registering a body route with a null handler throws NullPointerException at registration.
    try (var _ = new Web().post("/x", null, STRING_SUPPLIER)) {
    }
  }

  @Test(expectedExceptions = NullPointerException.class)
  public void body_nullSupplier_throws() {
    // Use case: Registering a body route with a null BodySupplier throws NullPointerException at registration.
    try (var _ = new Web().post("/x", (_, _, _) -> {}, (BodySupplier<String>) null)) {
    }
  }

  @Test
  public void body_pathParametersAvailable() throws Exception {
    // Use case: A body route's handler receives both the path parameter as a request attribute and the parsed body.
    try (var web = new Web()) {
      web.post("/users/{id}", (req, res, body) -> {
        res.setStatus(200);
        res.setHeader("X-Id", (String) req.getAttribute("id"));
        res.setHeader("X-Body", body);
      }, STRING_SUPPLIER);
      web.start(PORT);

      HttpResponse<String> response = sendWithBody("POST", "/users/42", "user-data");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-Id").orElse(null), "42");
      assertEquals(response.headers().firstValue("X-Body").orElse(null), "user-data");
    }
  }

  @Test
  public void body_perRouteMiddlewareAfterSupplier() throws Exception {
    // Use case: Middleware passed after the supplier wraps the body handler, so headers it sets before and after the
    // chain reach the response alongside the handler's.
    try (var web = new Web()) {
      web.post("/wrapped",
          (_, res, body) -> {
            res.setStatus(200);
            res.setHeader("X-Body", body);
          },
          STRING_SUPPLIER,
          (req, res, chain) -> {
            res.setHeader("X-Pre", "set");
            chain.next(req, res);
            res.setHeader("X-Post", "set");
          }
      );
      web.start(PORT);

      HttpResponse<String> response = sendWithBody("POST", "/wrapped", "data");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-Pre").orElse(null), "set");
      assertEquals(response.headers().firstValue("X-Post").orElse(null), "set");
      assertEquals(response.headers().firstValue("X-Body").orElse(null), "data");
    }
  }

  @Test
  public void body_routeMethod_acceptsMultipleVerbs() throws Exception {
    // Use case: route() with a body handler registers every listed verb, and each request reaches the handler with its
    // own method and body.
    try (var web = new Web()) {
      web.route(List.of("POST", "PUT"), "/multi",
          (req, res, body) -> {
            res.setStatus(200);
            res.setHeader("X-Method", req.getMethod().name());
            res.setHeader("X-Body", body);
          },
          STRING_SUPPLIER
      );
      web.start(PORT);

      // The first verb reaches the handler with its body.
      HttpResponse<String> resp = sendWithBody("POST", "/multi", "p");
      assertEquals(resp.statusCode(), 200);
      assertEquals(resp.headers().firstValue("X-Method").orElse(null), "POST");
      assertEquals(resp.headers().firstValue("X-Body").orElse(null), "p");

      // The second verb reaches the same handler with its own body.
      resp = sendWithBody("PUT", "/multi", "q");
      assertEquals(resp.statusCode(), 200);
      assertEquals(resp.headers().firstValue("X-Method").orElse(null), "PUT");
      assertEquals(resp.headers().firstValue("X-Body").orElse(null), "q");
    }
  }

  @Test
  public void body_route_escapeHatchForNonBodyVerbs() throws Exception {
    // Use case: route() gives a verb with no body overload, such as DELETE, a parsed body in the handler.
    try (var web = new Web()) {
      web.route(List.of("DELETE"), "/items/{id}",
          (_, res, body) -> {
            res.setStatus(200);
            res.setHeader("X-Body", body);
          },
          STRING_SUPPLIER
      );
      web.start(PORT);

      HttpResponse<String> response = sendWithBody("DELETE", "/items/42", "reason=cleanup");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-Body").orElse(null), "reason=cleanup");
    }
  }

  @Test
  public void body_supplierException_propagatesToServer() throws Exception {
    // Use case: A RuntimeException thrown by the supplier propagates to the server, which returns 500.
    try (var web = new Web()) {
      web.post("/boom", (_, res, _) -> res.setStatus(200), (_, _) -> {
        throw new RuntimeException("supplier failed");
      });
      web.start(PORT);

      HttpResponse<String> response = sendWithBody("POST", "/boom", "data");
      assertEquals(response.statusCode(), 500);
    }
  }

  @Test
  public void body_supplierReturnsNull_handlerCalledWithNullBody() throws Exception {
    // Use case: A supplier that returns null still invokes the handler, which receives a null body.
    try (var web = new Web()) {
      BodySupplier<String> emptySupplier = (_, _) -> null;
      web.post("/validated", (_, res, body) -> {
        res.setStatus(200);
        res.setHeader("X-Body-Null", String.valueOf(body == null));
      }, emptySupplier);
      web.start(PORT);

      HttpResponse<String> response = sendWithBody("POST", "/validated", "anything");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-Body-Null").orElse(null), "true");
    }
  }

  @Test
  public void body_supplierThrowsHTTPException_renderedBySafetyNet() throws Exception {
    // Use case: An HTTPException thrown by the supplier is rendered by the baseline safety net as a JSON error with its
    // status, even with no ExceptionHandler installed, and the handler never runs.
    try (var web = new Web()) {
      BodySupplier<String> rejectingSupplier = (_, _) -> {
        throw new BadRequestException("body was rejected");
      };
      web.post("/validated", (_, res, _) -> {
        res.setStatus(200);
        res.setHeader("X-Handler-Ran", "yes");
      }, rejectingSupplier);
      web.start(PORT);

      HttpResponse<String> response = sendWithBody("POST", "/validated", "anything");
      assertEquals(response.statusCode(), 400);
      assertEquals(response.body(), """
          {"error":"BadRequestException", "message":"body was rejected"}""");
      assertNull(response.headers().firstValue("X-Handler-Ran").orElse(null));
    }
  }
}
