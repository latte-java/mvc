/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests;

import module java.base;
import module java.net.http;
import module org.lattejava.http;
import module org.lattejava.web;
import module org.testng;

import static org.testng.Assert.*;

public class LifecycleTest extends BaseWebTest {

  @Test
  public void childPrefix_afterParentStart_throws() {
    // Use case: A child captured from prefix() shares the parent's started state, so registering a route on it after
    // start throws IllegalStateException.
    try (var web = new Web()) {
      var captured = new Web[1];
      web.prefix("/api", r -> captured[0] = r)
         .start(PORT);

      try {
        captured[0].get("/users", (_, res) -> res.setStatus(200));
        fail("Expected IllegalStateException");
      } catch (IllegalStateException expected) {
        // expected
      }
    }
  }

  @Test
  public void close_beforeStart_isSafe() {
    // Use case: close() on a Web whose server was never started returns without throwing.
    var web = new Web();
    web.close();  // Should not throw because the server was never started
  }

  @Test
  public void close_calledTwice_isIdempotent() {
    // Use case: A second close() on a started Web is a no-op and does not throw.
    var web = new Web().get("/test", (_, res) -> res.setStatus(200))
                       .start(PORT);
    web.close();
    web.close();  // Should not throw
  }

  @Test
  public void close_withShutdownTasks() {
    // Use case: A task registered with addShutdownTask() runs when the started Web is closed.
    AtomicBoolean shutdown = new AtomicBoolean(false);
    var web = new Web().addShutdownTask(() -> shutdown.set(true))
                       .start(PORT);
    web.close();
    assertTrue(shutdown.get());
  }

  @Test
  public void prefix_afterStart_throws() {
    // Use case: Adding a prefix group after start() throws IllegalStateException.
    try (var web = new Web().start(PORT)) {
      try {
        web.prefix("/api", r -> r.get("/users", (_, res) -> res.setStatus(200)));
        fail("Expected IllegalStateException");
      } catch (IllegalStateException expected) {
        // expected
      }
    }
  }

  @Test
  public void route_afterStart_throws() {
    // Use case: Both the verb shortcuts and route() throw IllegalStateException after start().
    try (var web = new Web().get("/before", (_, res) -> res.setStatus(200))
                            .start(PORT)) {
      // The verb shortcut is locked.
      try {
        web.get("/after", (_, res) -> res.setStatus(200));
        fail("Expected IllegalStateException");
      } catch (IllegalStateException expected) {
        // expected
      }

      // The generic route() is locked too.
      try {
        web.route(List.of("GET"), "/another", (_, res) -> res.setStatus(200));
        fail("Expected IllegalStateException");
      } catch (IllegalStateException expected) {
        // expected
      }
    }
  }

  @Test
  public void start_calledAfterStart_throws() {
    // Use case: The no-argument start() throws IllegalStateException on a Web already started with a port.
    try (var web = new Web().start(PORT)) {
      assertThrows(IllegalStateException.class, web::start);
    }
  }

  @Test
  public void start_calledTwice_throws() {
    // Use case: Starting a Web that's already running throws IllegalStateException and leaves its single listener in
    // place.
    try (var web = new Web().start(PORT)) {
      assertThrows(IllegalStateException.class, () -> web.start(PORT));
      assertEquals(web.configuration().getListeners().size(), 1);
    }
  }

  @Test
  public void start_noListeners_throws() {
    // Use case: The no-argument start() on a Web with no listener configured throws IllegalStateException.
    try (var web = new Web()) {
      assertThrows(IllegalStateException.class, web::start);
    }
  }

  @Test
  public void start_portInUse_throwsAndLeavesWebRegisterable() throws Exception {
    // Use case: When the port is in use, start() throws IllegalStateException and leaves the Web unstarted, so routes
    // can still be registered and a retry on a free port serves them from a single listener.
    try (var blocker = new Web()) {
      // Occupy the port with another server.
      blocker.get("/b", (_, res) -> res.setStatus(200));
      blocker.start(PORT);

      try (var web = new Web().get("/a", (_, res) -> res.setStatus(200))) {
        // Starting on the occupied port fails.
        assertThrows(IllegalStateException.class, () -> web.start(PORT));

        // The Web is still unstarted, so route registration continues to work.
        web.get("/c", (_, res) -> res.setStatus(201));

        // Retry on a free port.
        int freePort = freePort();
        web.start(freePort);
        assertEquals(web.configuration().getListeners().size(), 1);

        // Both routes are served on the new port.
        assertEquals(sendTo(freePort, "/a").statusCode(), 200);
        assertEquals(sendTo(freePort, "/c").statusCode(), 201);
      }
    }
  }

  @Test
  public void start_withConfiguration() throws Exception {
    // Use case: Settings applied through the with methods reach the server started by the no-argument start().
    try (var _ = new Web().withListener(new HTTPListenerConfiguration(PORT))
                          .withSendDateHeader(false)
                          .get("/ok", (_, res) -> res.setStatus(200))
                          .start()) {
      var response = send("GET", "/ok");
      assertEquals(response.statusCode(), 200);
      assertTrue(response.headers().firstValue("Date").isEmpty(), "Configuration settings should reach the server");
    }
  }

  @Test
  public void start_withConfiguration_baseDirFromConfiguration() throws Exception {
    // Use case: A base directory set with withBaseDir() is used to serve static files after the no-argument start().
    try (var _ = new Web().withListener(new HTTPListenerConfiguration(PORT))
                          .withBaseDir(Path.of("src/test/projects/static-resources"))
                          .files("/assets")
                          .start()) {
      assertEquals(send("GET", "/assets/app.css").statusCode(), 200);
    }
  }

  @Test
  public void start_withConfiguration_baseDirFromWeb() throws Exception {
    // Use case: A later baseDir() call overrides withBaseDir(), so static files come from the later directory.
    try (var _ = new Web().withListener(new HTTPListenerConfiguration(PORT))
                          .withBaseDir(Path.of("nowhere"))
                          .baseDir(Path.of("src/test/projects/static-resources"))
                          .files("/assets")
                          .start()) {
      assertEquals(send("GET", "/assets/app.css").statusCode(), 200);
    }
  }

  @Test
  public void start_withConfiguration_child_throws() {
    // Use case: Both start() forms throw IllegalStateException on a prefix child because only the root can start.
    try (var web = new Web()) {
      web.prefix("/api", r -> {
        assertThrows(IllegalStateException.class, r::start);
        assertThrows(IllegalStateException.class, () -> r.start(8080));
      });
    }
  }

  private static int freePort() throws IOException {
    try (var socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }

  private static HttpResponse<String> sendTo(int port, String path) throws Exception {
    try (var client = HttpClient.newHttpClient()) {
      return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
          HttpResponse.BodyHandlers.ofString());
    }
  }
}
