/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.test;

import module java.base;
import module org.lattejava.http;
import module org.lattejava.web;
import module org.lattejava.web.tests;
import module org.testng;

import static org.testng.Assert.*;

public class WebTestAsserterTest extends BaseWebTest {
  @DataProvider
  public static Object[][] failingAssertions() {
    return new Object[][]{
        {(Consumer<WebTestAsserter>) a -> a.assertStatus(201), "Status code does not match - expected [201] but found [302]"},
        {(Consumer<WebTestAsserter>) a -> a.assertHeader("X-Test", "other"), "Header [X-Test] does not match - expected [other] but found [value]"},
        {(Consumer<WebTestAsserter>) a -> a.assertHeader("X-Missing", "value"), "Header [X-Missing] does not match - expected [value] but found [null]"},
        {(Consumer<WebTestAsserter>) a -> a.assertHeaderStartsWith("X-Test", "other"), "Header [X-Test] does not start with [other]. The full value is [value] - expected [true] but found [false]"},
        {(Consumer<WebTestAsserter>) a -> a.assertHeaderStartsWith("X-Missing", "value"), "Header [X-Missing] does not start with [value]. The full value is [null] - expected [true] but found [false]"},
        {(Consumer<WebTestAsserter>) a -> a.assertRedirect(301, "/target"), "Status code does not match - expected [301] but found [302]"},
        {(Consumer<WebTestAsserter>) a -> a.assertRedirect(302, "/other"), "Header [Location] does not match - expected [/other] but found [/target]"},
        {(Consumer<WebTestAsserter>) a -> a.assertCookie("session", "other"), "Cookie [session] does not match - expected [other] but found [abc]"},
        {(Consumer<WebTestAsserter>) a -> a.assertCookie("missing", "abc"), "Cookie [missing] does not match - expected [abc] but found [null]"},
    };
  }

  @DataProvider
  public static Object[][] nullExpectedValues() {
    return new Object[][]{
        {(Consumer<WebTestAsserter>) a -> a.assertCookie("session", null), "[value] cannot be null"},
        {(Consumer<WebTestAsserter>) a -> a.assertHeader("X-Test", null), "[expected] cannot be null"},
        {(Consumer<WebTestAsserter>) a -> a.assertHeaderStartsWith("X-Test", null), "[expected] cannot be null"},
    };
  }

  private static Web redirectServer() {
    return new Web().get("/", (_, res) -> {
                      res.setStatus(302);
                      res.setHeader("Location", "/target");
                      res.setHeader("X-Test", "value");
                      res.addCookie(new Cookie("session", "abc"));
                    })
                    .start(PORT);
  }

  @Test(dataProvider = "failingAssertions")
  public void assertion_mismatchFails(Consumer<WebTestAsserter> assertion, String message) {
    // Use case: A response assertion that doesn't match fails with a message naming what was checked, the expected
    // value and the actual value.
    try (var _ = redirectServer()) {
      WebTestAsserter asserter = new WebTest(PORT).get("/");

      // The matching assertions pass, so each failure comes only from the mismatched value.
      asserter.assertRedirect(302, "/target")
              .assertHeader("X-Test", "value")
              .assertHeaderStartsWith("X-Test", "val")
              .assertCookie("session", "abc");

      var e = expectThrows(AssertionError.class, () -> assertion.accept(asserter));
      assertEquals(e.getMessage(), message);
    }
  }

  @Test(dataProvider = "nullExpectedValues")
  public void assertion_nullExpectedValueThrows(Consumer<WebTestAsserter> assertion, String message) {
    // Use case: A null expected value is a test-writing mistake, so it throws NullPointerException naming the argument.
    try (var _ = redirectServer()) {
      WebTestAsserter asserter = new WebTest(PORT).get("/");
      var e = expectThrows(NullPointerException.class, () -> assertion.accept(asserter));
      assertEquals(e.getMessage(), message);
    }
  }
}
