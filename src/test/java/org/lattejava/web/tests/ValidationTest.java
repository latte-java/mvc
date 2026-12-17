/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests;

import module java.base;
import module org.lattejava.web;
import module org.testng;

import static org.testng.Assert.*;

@SuppressWarnings("resource")
public class ValidationTest {
  private static final Handler OK = (_, res) -> res.setStatus(200);

  @DataProvider
  public static Object[][] conflictingRoutes() {
    return new Object[][]{
        {"/test", "/test", "Duplicate route registration for method [GET] on pathSpec [/test]"},
        {"/users/{id}", "/users/{userId}", "Conflicting parameter names at same position: existing=[id], new=[userId]"}
    };
  }

  @DataProvider
  public static Object[][] invalidMethods() {
    return new Object[][]{
        {List.of(), "At least one HTTP method is required"},
        {Collections.singletonList(null), "HTTP method must not be null"},
        {List.of(""), "HTTP method must not be blank"},
        {List.of("  "), "HTTP method must not be blank"},
        {List.of("GET1"), "Invalid HTTP method [GET1]"},
        {List.of("GET!"), "Invalid HTTP method [GET!]"},
        {List.of("GE T"), "Invalid HTTP method [GE T]"}
    };
  }

  @DataProvider
  public static Object[][] invalidPathSpecs() {
    return new Object[][]{
        // Start of the path spec.
        {"", "pathSpec must not be empty"},
        {"users", "pathSpec must start with [/]: [users]"},

        // Literal characters, at the start of a segment and inside one.
        {"/emoji/%F0%9F%98%80", "pathSpec contains invalid character [%] at position 7: [/emoji/%F0%9F%98%80]"},
        {"/hello world", "pathSpec contains invalid character [ ] at position 6: [/hello world]"},
        {"/hello\tworld", "pathSpec contains invalid character [\t] at position 6: [/hello\tworld]"},

        // Braces.
        {"/users/foo{id}",
            "Invalid parameter syntax — mixed literal and parameter in segment: [foo] in [/users/foo{id}]"},
        {"/users/id}", "Invalid parameter syntax (unopened [}]): in [/users/id}]"},
        {"/users/{", "Invalid parameter syntax (unclosed [{]): in [/users/{]"},
        {"/users/{id", "Invalid parameter syntax (unclosed [{]): in [/users/{id]"},
        {"/users/{id}x", "Unexpected content after parameter at position 11 in [/users/{id}x]"},

        // Parameter names.
        {"/users/{}", "Empty parameter name: [{}] in [/users/{}]"},
        {"/users/{1abc}", "Invalid parameter name starting with [1] in [/users/{1abc}]"},
        {"/users/{ id }", "Invalid parameter name starting with [ ] in [/users/{ id }]"},
        {"/users/{my-id}", "Invalid character [-] in parameter name in [/users/{my-id}]"},
        {"/users/{id}/posts/{id}", "Duplicate parameter name [id] in pathSpec [/users/{id}/posts/{id}]"}
    };
  }

  @DataProvider
  public static Object[][] nullArguments() {
    return new Object[][]{
        {(Consumer<Web>) web -> web.route(null, "/test", OK), "methods cannot be null"},
        {(Consumer<Web>) web -> web.route(List.of("GET"), null, OK), "pathSpec cannot be null"},
        {(Consumer<Web>) web -> web.route(List.of("GET"), "/test", (Handler) null), "handler cannot be null"},
        {(Consumer<Web>) web -> web.prefix(null, _ -> {}), "newPrefix cannot be null"},
        {(Consumer<Web>) web -> web.prefix("/api", null), "group cannot be null"}
    };
  }

  @Test(dataProvider = "conflictingRoutes")
  public void route_conflict_throws(String first, String second, String message) {
    // Use case: Registering a route that collides with an earlier one throws IllegalStateException naming the
    // conflict.
    var web = new Web().get(first, OK);
    var e = expectThrows(IllegalStateException.class, () -> web.get(second, OK));
    assertEquals(e.getMessage(), message);
  }

  @Test(dataProvider = "invalidMethods")
  public void route_invalidMethod_throws(List<String> methods, String message) {
    // Use case: A missing, null, blank or non-token method throws IllegalArgumentException at registration.
    var e = expectThrows(IllegalArgumentException.class, () -> new Web().route(methods, "/test", OK));
    assertEquals(e.getMessage(), message);
  }

  @Test(dataProvider = "invalidPathSpecs")
  public void route_invalidPathSpec_throws(String pathSpec, String message) {
    // Use case: A path spec that breaks the path grammar throws IllegalArgumentException naming the problem and the
    // spec.
    var e = expectThrows(IllegalArgumentException.class, () -> new Web().get(pathSpec, OK));
    assertEquals(e.getMessage(), message);
  }

  @Test(dataProvider = "nullArguments")
  public void route_nullArgument_throws(Consumer<Web> call, String message) {
    // Use case: A null argument to route or prefix registration throws NullPointerException naming the argument.
    var e = expectThrows(NullPointerException.class, () -> call.accept(new Web()));
    assertEquals(e.getMessage(), message);
  }
}
