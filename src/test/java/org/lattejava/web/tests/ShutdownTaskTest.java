/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests;

import module java.base;
import module org.lattejava.web;
import module org.testng;

import static org.testng.Assert.*;

/**
 * Tests the rules for the tasks added with {@link Web#addShutdownTask(Runnable)}.
 */
public class ShutdownTaskTest extends BaseWebTest {
  private static boolean acceptsConnections() {
    try (var _ = new Socket("localhost", PORT)) {
      return true;
    } catch (IOException e) {
      return false;
    }
  }

  @Test
  public void addShutdownTask_rejectsNull() {
    // Use case: A null task is rejected when it is added rather than failing when the Web closes.
    try (var web = new Web()) {
      NullPointerException e = expectThrows(NullPointerException.class, () -> web.addShutdownTask(null));
      assertEquals(e.getMessage(), "task must not be null");
    }
  }

  @Test
  public void close_beforeStart_runsTasks() {
    // Use case: Closing a Web that was never started still runs its shutdown tasks.
    List<String> ran = new ArrayList<>();
    var web = new Web().addShutdownTask(() -> ran.add("task"));
    web.close();
    assertEquals(ran, List.of("task"));
  }

  @Test
  public void close_runsTasksInOrderAfterServerStops() {
    // Use case: Closing a started Web stops the server first and then runs every shutdown task in the order it was
    // added, including a task added after start.
    List<String> ran = new ArrayList<>();
    var web = new Web().addShutdownTask(() -> ran.add("first, accepting connections [" + acceptsConnections() + "]"))
                       .addShutdownTask(() -> ran.add("second"))
                       .start(PORT);
    web.addShutdownTask(() -> ran.add("added after start"));

    // The tasks wait for close.
    assertTrue(acceptsConnections());
    assertEquals(ran, List.of());

    web.close();
    assertEquals(ran, List.of("first, accepting connections [false]", "second", "added after start"));
  }
}
