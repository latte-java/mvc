/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.middleware;

import module java.net.http;
import module org.lattejava.http;
import module org.lattejava.web;
import module org.testng;

import org.lattejava.web.tests.*;

import static org.testng.Assert.*;

public class MiddlewareTest extends BaseWebTest {

  @Test
  public void middleware_404OutsidePrefix_doesNotRunPrefixMiddlewares() throws Exception {
    // Use case: An unmatched path outside a prefix returns 404 and runs the root middleware but skips the prefix
    // middleware.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.install((req, res, chain) -> {
        order.add("root");
        chain.next(req, res);
      });
      web.prefix("/api", api -> api.install((req, res, chain) -> {
        order.add("api-mw");
        chain.next(req, res);
      }));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/other");
      assertEquals(response.statusCode(), 404);
      assertEquals(order, java.util.List.of("root"));
    }
  }

  @Test
  public void middleware_405_rootMiddlewareCanAnswerOptions() throws Exception {
    // Use case: A root middleware that answers OPTIONS sees a preflight for a route that has no OPTIONS handler.
    try (var web = new Web()) {
      web.install((req, res, chain) -> {
        if (req.getMethod().is(HTTPMethod.OPTIONS)) {
          res.setStatus(204);
          res.setHeader("Access-Control-Allow-Methods", "POST");
          return;
        }

        chain.next(req, res);
      });
      web.post("/api/users", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("OPTIONS", "/api/users");
      assertEquals(response.statusCode(), 204);
      assertEquals(response.headers().firstValue("Access-Control-Allow-Methods").orElse(null), "POST");
    }
  }

  @Test
  public void middleware_405_runsRootAndPrefixMiddlewares() throws Exception {
    // Use case: A method mismatch runs the root and prefix middleware, skips the middleware of sibling prefixes, and
    // then returns 405 with the Allow header.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.install((req, res, chain) -> {
        order.add("root");
        chain.next(req, res);
      });
      web.prefix("/api", api -> {
        api.install((req, res, chain) -> {
          order.add("api-mw");
          chain.next(req, res);
        });
        api.get("/users", (_, res) -> res.setStatus(200));
      });
      web.prefix("/admin", admin -> admin.install((req, res, chain) -> {
        order.add("admin-mw");
        chain.next(req, res);
      }));
      web.start(PORT);

      HttpResponse<String> response = send("POST", "/api/users");
      assertEquals(response.statusCode(), 405);
      assertEquals(response.headers().firstValue("Allow").orElse(null), "GET, HEAD");
      assertEquals(order, java.util.List.of("root", "api-mw"));
    }
  }

  @Test
  public void middleware_canModifyResponseAfterHandler() throws Exception {
    // Use case: A middleware can set a response header after chain.next() returns.
    try (var web = new Web()) {
      web.install((req, res, chain) -> {
        chain.next(req, res);
        // After handler ran
        res.setHeader("X-Post-Handler", "yes");
      });
      web.get("/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/test");
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("X-Post-Handler").orElse(null), "yes");
    }
  }

  @Test
  public void middleware_executionOrder_filteredGlobalThenPerRoute() throws Exception {
    // Use case: A global FilteredMiddleware that doesn't match the path is skipped and the rest of the chain runs in
    // order.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.get("/test",
          (_, res) -> {
            order.add("handler");
            res.setStatus(200);
          },
          (req, res, chain) -> {
            order.add("r1");
            chain.next(req, res);
          },
          (req, res, chain) -> {
            order.add("r2");
            chain.next(req, res);
          }
      );
      web.install(new FilteredMiddleware("/invalid", (req, res, chain) -> {
        order.add("g1");
        chain.next(req, res);
      }));
      web.install((req, res, chain) -> {
        order.add("g2");
        chain.next(req, res);
      });
      web.start(PORT);

      send("GET", "/test");
      assertEquals(order, java.util.List.of("g2", "r1", "r2", "handler"));
    }
  }

  @Test
  public void middleware_executionOrder_globalInstalledAfterRoute() throws Exception {
    // Use case: The route and its per-route middlewares are registered first and the global middlewares are installed
    // afterward. The globals still run first, in install order, then the per-route middlewares, then the handler.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.get("/test",
          (_, res) -> {
            order.add("handler");
            res.setStatus(200);
          },
          (req, res, chain) -> {
            order.add("r1");
            chain.next(req, res);
          },
          (req, res, chain) -> {
            order.add("r2");
            chain.next(req, res);
          }
      );
      web.install((req, res, chain) -> {
        order.add("g1");
        chain.next(req, res);
      });
      web.install((req, res, chain) -> {
        order.add("g2");
        chain.next(req, res);
      });
      web.start(PORT);

      send("GET", "/test");
      assertEquals(order, java.util.List.of("g1", "g2", "r1", "r2", "handler"));
    }
  }

  @Test
  public void middleware_executionOrder_globalInstalledBeforeRoute() throws Exception {
    // Use case: The global middlewares are installed first and the route with its per-route middlewares is registered
    // afterward. The globals run first, in install order, then the per-route middlewares, then the handler.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.install((req, res, chain) -> {
        order.add("g1");
        chain.next(req, res);
      });
      web.install((req, res, chain) -> {
        order.add("g2");
        chain.next(req, res);
      });
      web.get("/test",
          (_, res) -> {
            order.add("handler");
            res.setStatus(200);
          },
          (req, res, chain) -> {
            order.add("r1");
            chain.next(req, res);
          },
          (req, res, chain) -> {
            order.add("r2");
            chain.next(req, res);
          }
      );
      web.start(PORT);

      send("GET", "/test");
      assertEquals(order, java.util.List.of("g1", "g2", "r1", "r2", "handler"));
    }
  }

  @DataProvider
  public Object[][] filteredPaths() {
    return new Object[][]{
        {"/admin", "/admin/users", 401},
        {"/admin", "/admin", 401},
        {"/admin", "/administrators", 200},
        {"/admin", "/public", 200},
        {"/admin/", "/admin/users", 401},
    };
  }

  @Test(dataProvider = "filteredPaths")
  public void middleware_filtered_runsOnlyUnderPrefix(String prefix, String path, int expectedStatus) throws Exception {
    // Use case: A FilteredMiddleware runs its wrapped middleware, which can stop the request, only for the prefix and
    // paths below it at a slash boundary, and every other path goes straight to the rest of the chain.
    try (var web = new Web()) {
      web.install(new FilteredMiddleware(prefix, (_, res, _) -> res.setStatus(401)));
      web.get(path, (_, res) -> res.setStatus(200));
      web.start(PORT);

      assertEquals(send("GET", path).statusCode(), expectedStatus);
    }
  }

  @Test
  public void middleware_installAfterRouteInSamePrefix_stillApplies() throws Exception {
    // Use case: Middleware installed in a prefix after its route is registered still runs before that route's handler.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.prefix("/api", api -> {
        api.get("/users", (_, res) -> {
          order.add("handler");
          res.setStatus(200);
        });
        api.install((req, res, chain) -> {
          order.add("api-mw");
          chain.next(req, res);
        });
      });
      web.start(PORT);

      send("GET", "/api/users");
      assertEquals(order, java.util.List.of("api-mw", "handler"));
    }
  }

  @Test(expectedExceptions = IllegalStateException.class)
  public void middleware_installAfterStart_throws() {
    // Use case: Calling install() after the server starts throws IllegalStateException.
    try (var web = new Web()) {
      web.start(PORT);
      web.install((req, res, chain) -> chain.next(req, res));
    }
  }

  @Test
  public void middleware_installInsidePrefix_doesNotApplyOutside() throws Exception {
    // Use case: Middleware installed inside a prefix runs for routes in that prefix and is skipped for routes outside
    // it.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.prefix("/api", api -> {
        api.install((req, res, chain) -> {
          order.add("api-mw");
          chain.next(req, res);
        });
        api.get("/users", (_, res) -> {
          order.add("api-handler");
          res.setStatus(200);
        });
      });
      web.get("/other", (_, res) -> {
        order.add("other-handler");
        res.setStatus(200);
      });
      web.start(PORT);

      send("GET", "/api/users");
      send("GET", "/other");

      assertEquals(order, java.util.List.of("api-mw", "api-handler", "other-handler"));
    }
  }

  @Test
  public void middleware_installOnParameterPrefix_throws() {
    // Use case: Installing middleware on a prefix that has a path parameter throws, because such middleware would never
    // run. Routes and per-route middleware on a parameter prefix still work.
    try (var web = new Web()) {
      Middleware reject = (_, res, _) -> res.setStatus(401);
      IllegalArgumentException e = expectThrows(IllegalArgumentException.class,
          () -> web.prefix("/orgs/{org}", org -> org.install(reject)));
      assertTrue(e.getMessage().contains("[/orgs/{org}]"), e.getMessage());

      expectThrows(IllegalArgumentException.class,
          () -> web.prefix("/orgs/{org}", org -> org.prefix("/members", members -> members.install(reject))));

      web.prefix("/orgs/{org}", org -> org.get("/members", (_, res) -> res.setStatus(200), reject));
    }
  }

  @Test
  public void middleware_installedGlobal_runsForAllRoutes() throws Exception {
    // Use case: Middleware installed at the root runs ahead of the handler on every route.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.install((req, res, chain) -> {
        order.add("global");
        chain.next(req, res);
      });
      web.get("/a", (_, res) -> {
        order.add("handler-a");
        res.setStatus(200);
      });
      web.get("/b", (_, res) -> {
        order.add("handler-b");
        res.setStatus(200);
      });
      web.start(PORT);

      send("GET", "/a");
      send("GET", "/b");

      assertEquals(order, java.util.List.of("global", "handler-a", "global", "handler-b"));
    }
  }

  @Test
  public void middleware_multipleInstallCalls_appendInOrder() throws Exception {
    // Use case: Middleware added across several install() calls runs in the order it was added.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.install(
          (req, res, chain) -> {
            order.add("first");
            chain.next(req, res);
          }
      );
      web.install(
          (req, res, chain) -> {
            order.add("second");
            chain.next(req, res);
          },
          (req, res, chain) -> {
            order.add("third");
            chain.next(req, res);
          }
      );
      web.get("/test", (_, res) -> {
        order.add("handler");
        res.setStatus(200);
      });
      web.start(PORT);

      send("GET", "/test");
      assertEquals(order, java.util.List.of("first", "second", "third", "handler"));
    }
  }

  @Test
  public void middleware_multipleInstallsOnSamePrefix_preserveOrder() throws Exception {
    // Use case: Multiple install() calls in one prefix run in install order before the handler.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.prefix("/api", api -> {
        api.install((req, res, chain) -> {
          order.add("a");
          chain.next(req, res);
        });
        api.install((req, res, chain) -> {
          order.add("b");
          chain.next(req, res);
        });
        api.get("/users", (_, res) -> {
          order.add("handler");
          res.setStatus(200);
        });
      });
      web.start(PORT);

      send("GET", "/api/users");
      assertEquals(order, java.util.List.of("a", "b", "handler"));
    }
  }

  @Test
  public void middleware_nestedPrefix_outerRunsBeforeInner() throws Exception {
    // Use case: Middleware on nested prefixes runs from the outermost prefix inward, then the handler.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.install((req, res, chain) -> {
        order.add("root");
        chain.next(req, res);
      });
      web.prefix("/api", api -> api.install((req, res, chain) -> {
        order.add("api");
        chain.next(req, res);
      }).prefix("/v1", v1 -> v1.install((req, res, chain) -> {
        order.add("v1");
        chain.next(req, res);
      }).get("/users", (_, res) -> {
        order.add("handler");
        res.setStatus(200);
      })));
      web.start(PORT);

      send("GET", "/api/v1/users");
      assertEquals(order, java.util.List.of("root", "api", "v1", "handler"));
    }
  }

  @Test
  public void middleware_noMiddlewares_stillWorks() throws Exception {
    // Use case: A route with no middleware installed still reaches its handler.
    try (var web = new Web()) {
      web.get("/test", (_, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/test");
      assertEquals(response.statusCode(), 200);
    }
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void middleware_nullEntry_throws() {
    // Use case: Passing a null middleware to install() throws IllegalArgumentException.
    new Web().install((Middleware) null);
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void middleware_nullRouteMiddleware_throws() {
    // Use case: Passing a null per-route middleware when registering a route throws IllegalArgumentException.
    new Web().get("/test", (_, _) -> {
    }, (Middleware) null);
  }

  @Test
  public void middleware_perRouteRunsAfterPrefix() throws Exception {
    // Use case: Prefix middleware runs before a route's own middleware, then the handler.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.prefix("/api", api -> {
        api.install((req, res, chain) -> {
          order.add("prefix");
          chain.next(req, res);
        });
        api.get("/users",
            (_, res) -> {
              order.add("handler");
              res.setStatus(200);
            },
            (req, res, chain) -> {
              order.add("per-route");
              chain.next(req, res);
            });
      });
      web.start(PORT);

      send("GET", "/api/users");
      assertEquals(order, java.util.List.of("prefix", "per-route", "handler"));
    }
  }

  @Test
  public void middleware_perRoute_runsOnlyForThatRoute() throws Exception {
    // Use case: Per-route middleware runs only for the route it's attached to.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      Middleware m = (req, res, chain) -> {
        order.add("m");
        chain.next(req, res);
      };
      web.get("/a", (_, res) -> {
        order.add("handler-a");
        res.setStatus(200);
      }, m);
      web.get("/b", (_, res) -> {
        order.add("handler-b");
        res.setStatus(200);
      });
      web.start(PORT);

      send("GET", "/a");
      send("GET", "/b");

      assertEquals(order, java.util.List.of("m", "handler-a", "handler-b"));
    }
  }

  @Test
  public void middleware_prefix404_runsPrefixMiddlewares() throws Exception {
    // Use case: An unmatched path inside a prefix returns 404 and still runs the prefix middleware.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.prefix("/api", api -> api.install((req, res, chain) -> {
        order.add("api-mw");
        chain.next(req, res);
      }));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/api/nothing");
      assertEquals(response.statusCode(), 404);
      assertEquals(order, java.util.List.of("api-mw"));
    }
  }

  @Test
  public void middleware_prefixBoundary_apixDoesNotMatchApiPrefix() throws Exception {
    // Use case: A prefix matches only on a segment boundary, so a path that merely starts with the same characters
    // skips its middleware.
    try (var web = new Web()) {
      var order = new java.util.ArrayList<String>();
      web.prefix("/api", api -> api.install((req, res, chain) -> {
        order.add("api-mw");
        chain.next(req, res);
      }));
      web.get("/apix", (_, res) -> {
        order.add("apix-handler");
        res.setStatus(200);
      });
      web.start(PORT);

      send("GET", "/apix");
      assertEquals(order, java.util.List.of("apix-handler"));
    }
  }

  @Test
  public void middleware_seesPathParameters() throws Exception {
    // Use case: Path parameters are set as request attributes before middleware runs, so middleware can read them.
    try (var web = new Web()) {
      var captured = new java.util.ArrayList<String>();
      web.install((req, res, chain) -> {
        captured.add((String) req.getAttribute("id"));
        chain.next(req, res);
      });
      web.get("/users/{id}", (_, res) -> res.setStatus(200));
      web.start(PORT);

      send("GET", "/users/42");
      assertEquals(captured, java.util.List.of("42"));
    }
  }

  @Test
  public void middleware_shortCircuits_whenNextNotCalled() throws Exception {
    // Use case: A middleware that doesn't call chain.next() stops the request, and its response reaches the client in
    // place of the handler's.
    try (var web = new Web()) {
      web.install((_, res, _) -> {
        res.setStatus(401);
        // Intentionally does not call chain.next()
      });
      web.get("/secured", (req, res) -> res.setStatus(200));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/secured");
      assertEquals(response.statusCode(), 401);
    }
  }
}
