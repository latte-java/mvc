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
  @DataProvider
  public static Object[][] callsAfterStart() {
    return new Object[][]{
        {(Consumer<Web>) web -> web.get("/after", (_, res) -> res.setStatus(200)),
            "Cannot register routes after Web has been started"},
        {(Consumer<Web>) web -> web.route(List.of("GET"), "/another", (_, res) -> res.setStatus(200)),
            "Cannot register routes after Web has been started"},
        {(Consumer<Web>) web -> web.prefix("/api", r -> r.get("/users", (_, res) -> res.setStatus(200))),
            "Cannot register routes after Web has been started"},
        {(Consumer<Web>) web -> web.baseDir(Path.of("src/test/projects/static-resources")),
            "Cannot set baseDir after Web has been started"},
        {(Consumer<Web>) web -> web.injector(LifecycleTest::noInstance),
            "Cannot set injector after Web has been started"},
        {(Consumer<Web>) Web::start, "Web has already been started"}
    };
  }

  @DataProvider
  public static Object[][] rootOnlyCalls() {
    return new Object[][]{
        {(Consumer<Web>) Web::start, "Cannot call start on a prefix child Web instance"},
        {(Consumer<Web>) child -> child.start(8080), "Cannot call start on a prefix child Web instance"},
        {(Consumer<Web>) Web::close, "Cannot call close on a prefix child Web instance"},
        {(Consumer<Web>) child -> child.injector(LifecycleTest::noInstance),
            "Cannot call injector on a prefix child Web instance"}
    };
  }

  private static <T> T noInstance(Class<T> type) {
    return null;
  }

  @Test(dataProvider = "callsAfterStart")
  public void afterStart_throws(Consumer<Web> call, String message) {
    // Use case: Registration and configuration calls on a started Web throw IllegalStateException naming the locked
    // operation.
    try (var web = new Web().get("/before", (_, res) -> res.setStatus(200))
                            .start(PORT)) {
      var e = expectThrows(IllegalStateException.class, () -> call.accept(web));
      assertEquals(e.getMessage(), message);
    }
  }

  @Test
  public void childPrefix_afterParentStart_throws() {
    // Use case: A child captured from prefix() shares the parent's started state, so registering a route on it after
    // start throws IllegalStateException.
    try (var web = new Web()) {
      var captured = new Web[1];
      web.prefix("/api", r -> captured[0] = r)
         .start(PORT);

      var e = expectThrows(IllegalStateException.class,
          () -> captured[0].get("/users", (_, res) -> res.setStatus(200)));
      assertEquals(e.getMessage(), "Cannot register routes after Web has been started");
    }
  }

  @Test(dataProvider = "rootOnlyCalls")
  public void child_rootOnlyCall_throws(Consumer<Web> call, String message) {
    // Use case: A call that only the root Web may make throws IllegalStateException on a prefix child.
    try (var web = new Web()) {
      web.prefix("/api", child -> {
        var e = expectThrows(IllegalStateException.class, () -> call.accept(child));
        assertEquals(e.getMessage(), message);
      });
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
  public void start_calledTwice_throws() {
    // Use case: Starting a Web that's already running throws IllegalStateException and leaves its single listener in
    // place.
    try (var web = new Web().start(PORT)) {
      var e = expectThrows(IllegalStateException.class, () -> web.start(PORT));
      assertEquals(e.getMessage(), "Web has already been started");
      assertEquals(web.configuration().getListeners().size(), 1);
    }
  }

  @Test
  public void start_noListeners_throws() {
    // Use case: The no-argument start() on a Web with no listener configured throws IllegalStateException.
    try (var web = new Web()) {
      var e = expectThrows(IllegalStateException.class, web::start);
      assertEquals(e.getMessage(), "No listeners are configured");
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
        var e = expectThrows(IllegalStateException.class, () -> web.start(PORT));
        assertEquals(e.getMessage(),
            "Unable to start the HTTP server because one of the listeners threw an exception.");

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
