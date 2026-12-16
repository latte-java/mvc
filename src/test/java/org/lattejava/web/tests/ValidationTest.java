/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests;

import module org.lattejava.web;
import module org.testng;

import static org.testng.Assert.*;

@SuppressWarnings("resource")
public class ValidationTest {

  // -------------------------------------------------------------------------
  // Path validation: registration throws IllegalArgumentException
  // -------------------------------------------------------------------------

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_blankMethodEntry_throws() {
    // Use case: A method list with a whitespace-only entry throws IllegalArgumentException at registration.
    new Web().route(java.util.List.of("  "), "/test", (_, _) -> {
    });
  }

  @Test
  public void route_conflictingParamNames_throws() {
    // Use case: Reusing a parameter position with a different name than an existing route throws IllegalStateException.
    var web = new Web();
    web.get("/users/{id}", (_, res) -> res.setStatus(200));
    try {
      web.get("/users/{userId}", (_, res) -> res.setStatus(200));
      fail("Expected IllegalStateException");
    } catch (IllegalStateException expected) {
      // expected
    }
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_duplicateParamNames_throws() {
    // Use case: A path spec that uses the same parameter name twice throws IllegalArgumentException.
    new Web().get("/users/{id}/posts/{id}", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalStateException.class)
  public void route_duplicateRegistration_throws() {
    // Use case: Registering a second handler for the same method and path throws IllegalStateException.
    var web = new Web();
    web.get("/test", (_, res) -> res.setStatus(200));
    web.get("/test", (_, res) -> res.setStatus(201));
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_emptyMethods_throws() {
    // Use case: route() with an empty method list is rejected with IllegalArgumentException.
    new Web().route(java.util.List.of(), "/test", (_, res) -> res.setStatus(200));
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_emptyParamName_throws() {
    // Use case: A parameter with an empty name in the path spec throws IllegalArgumentException.
    new Web().get("/users/{}", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_emptyPath_throws() {
    // Use case: An empty path spec is rejected with IllegalArgumentException.
    new Web().get("", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_methodWithDigits_throws() {
    // Use case: A method name containing a digit throws IllegalArgumentException.
    new Web().route(java.util.List.of("GET1"), "/test", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_methodWithInvalidChar_throws() {
    // Use case: A method name containing punctuation throws IllegalArgumentException.
    new Web().route(java.util.List.of("GET!"), "/test", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_methodWithWhitespace_throws() {
    // Use case: A method name with an inner space throws IllegalArgumentException.
    new Web().route(java.util.List.of("GE T"), "/test", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_mixedLiteralAndParam_throws() {
    // Use case: A segment that mixes literal text and a parameter throws IllegalArgumentException.
    new Web().get("/users/foo{id}", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_noLeadingSlash_throws() {
    // Use case: A path spec without a leading slash throws IllegalArgumentException.
    new Web().get("users", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_nullMethodEntry_throws() {
    // Use case: A method list with a null entry throws IllegalArgumentException.
    var list = new java.util.ArrayList<String>();
    list.add(null);
    new Web().route(list, "/test", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_paramNameStartsWithDigit_throws() {
    // Use case: A parameter name starting with a digit isn't a Java identifier and throws IllegalArgumentException.
    new Web().get("/users/{1abc}", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_paramNameWithHyphen_throws() {
    // Use case: A parameter name containing a hyphen breaks Java identifier rules and throws IllegalArgumentException.
    new Web().get("/users/{my-id}", (_, _) -> {
    });
  }

  // -------------------------------------------------------------------------
  // Method validation
  // -------------------------------------------------------------------------

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_paramNameWithSpace_throws() {
    // Use case: A parameter name padded with spaces isn't trimmed and throws IllegalArgumentException.
    new Web().get("/users/{ id }", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_pathWithControlChar_throws() {
    // Use case: A literal segment containing a control character throws IllegalArgumentException.
    new Web().get("/hello\tworld", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_pathWithSpace_throws() {
    // Use case: A literal segment containing an unencoded space is rejected with IllegalArgumentException.
    new Web().get("/hello world", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_percentInPathSpec_throws() {
    // Use case: A percent-encoded path spec throws IllegalArgumentException because the percent sign isn't an allowed
    // path character.
    new Web().get("/emoji/%F0%9F%98%80", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_unclosedParam_throws() {
    // Use case: A parameter opened without a closing brace throws IllegalArgumentException.
    new Web().get("/users/{id", (_, _) -> {
    });
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void route_unopenedParam_throws() {
    // Use case: A closing brace with no opening brace throws IllegalArgumentException.
    new Web().get("/users/id}", (_, _) -> {
    });
  }
}
