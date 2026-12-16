/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.test;

import module java.base;
import module org.lattejava.web;
import module org.testng;

import static org.testng.Assert.*;

@Test
public class StringBodyAsserterTest {

  @Test
  public void chaining_multipleAssertions() {
    // Use case: Every assertion returns the asserter, so different assertions chain in one expression and all pass for
    // a matching body.
    asserterFor("Hello, World!")
        .contains("Hello")
        .contains("World")
        .doesNotContain("Goodbye")
        .matches(".*World.*")
        .notEqualTo("Goodbye")
        .isNotEmpty();
  }

  @Test
  public void contains_absentFails() {
    // Use case: contains fails when the body doesn't hold the substring.
    var asserter = asserterFor("Hello");
    expectAssertionError(() -> asserter.contains("World"), "Body does not contain substring");
  }

  @Test
  public void contains_nullBodyFails() {
    // Use case: contains fails with an assertion error instead of a NullPointerException when the body is null.
    var asserter = new StringBodyAsserter();
    asserter.body(null);
    expectAssertionError(() -> asserter.contains("anything"), "Body does not contain substring");
  }

  @Test
  public void contains_present() {
    // Use case: contains passes for substrings at the start, middle and end of the body.
    asserterFor("Hello, World!")
        .contains("Hello")
        .contains("World")
        .contains(", ");
  }

  @Test
  public void doesNotContain_absent() {
    // Use case: doesNotContain passes, and chains, when the body holds none of the substrings.
    asserterFor("Hello").doesNotContain("World")
                        .doesNotContain("Goodbye");
  }

  @Test
  public void doesNotContain_nullBodyPasses() {
    // Use case: doesNotContain passes for a null body, since a null body contains nothing.
    var asserter = new StringBodyAsserter();
    asserter.body(null);
    asserter.doesNotContain("anything");
  }

  @Test
  public void doesNotContain_presentFails() {
    // Use case: doesNotContain fails with a message naming the substring when the body holds it.
    var asserter = asserterFor("Hello, World!");
    expectAssertionError(() -> asserter.doesNotContain("World"),
        "Body unexpectedly contains substring [World]");
  }

  @Test
  public void equalTo_emptyMatchesEmpty() {
    // Use case: An empty body is equal to the empty string.
    asserterFor("").equalTo("");
  }

  @Test
  public void equalTo_match() {
    // Use case: equalTo passes when the decoded body is exactly the expected string.
    asserterFor("Hello, World!").equalTo("Hello, World!");
  }

  @Test
  public void equalTo_mismatchUsesTestNGFormat() {
    // Use case: equalTo fails on a different body with a TestNG-style message showing the expected and actual values.
    var asserter = asserterFor("Hello");
    expectAssertionError(() -> asserter.equalTo("Goodbye"),
        "Body does not match - expected [Goodbye] but found [Hello]");
  }

  @Test
  public void equalTo_nullBodyFailsWithFormat() {
    // Use case: equalTo fails for a null body with a TestNG-style message that reports the body as null.
    var asserter = new StringBodyAsserter();
    asserter.body(null);
    expectAssertionError(() -> asserter.equalTo("Hello"),
        "expected [Hello] but found [null]");
  }

  @Test
  public void isEmpty_emptyPasses() {
    // Use case: isEmpty passes for an empty body.
    asserterFor("").isEmpty();
  }

  @Test
  public void isEmpty_nonEmptyFails() {
    // Use case: isEmpty fails when the body has content.
    var asserter = asserterFor("Hello");
    expectAssertionError(asserter::isEmpty, "Body is not empty");
  }

  @Test
  public void isEmpty_nullPasses() {
    // Use case: isEmpty treats a null body as empty and passes.
    var asserter = new StringBodyAsserter();
    asserter.body(null);
    asserter.isEmpty();
  }

  @Test
  public void isNotEmpty_emptyFails() {
    // Use case: isNotEmpty fails for an empty body.
    var asserter = asserterFor("");
    expectAssertionError(asserter::isNotEmpty, "Body is empty");
  }

  @Test
  public void isNotEmpty_nonEmptyPasses() {
    // Use case: isNotEmpty passes when the body has content.
    asserterFor("Hello").isNotEmpty();
  }

  @Test
  public void isNotEmpty_nullFails() {
    // Use case: isNotEmpty treats a null body as empty and fails.
    var asserter = new StringBodyAsserter();
    asserter.body(null);
    expectAssertionError(asserter::isNotEmpty, "Body is empty");
  }

  @Test
  public void matches_anchorBehaviorIsFullMatch() {
    // Use case: matches requires the whole body to match, so a regex that only matches part of it fails.
    var asserter = asserterFor("prefix-hello-123-suffix");
    expectAssertionError(() -> asserter.matches("[a-z]+-\\d+"),
        "Body does not match regex");
  }

  @Test
  public void matches_fullMatch() {
    // Use case: matches passes when the regex matches the entire body.
    asserterFor("hello-123").matches("[a-z]+-\\d+");
  }

  @Test
  public void matches_nullBodyFails() {
    // Use case: matches fails for a null body, even with a pattern that accepts any string.
    var asserter = new StringBodyAsserter();
    asserter.body(null);
    expectAssertionError(() -> asserter.matches(".*"), "Body does not match regex [.*]");
  }

  @Test
  public void notEqualTo_different() {
    // Use case: notEqualTo passes when the body differs from the given string.
    asserterFor("Hello").notEqualTo("Goodbye");
  }

  @Test
  public void notEqualTo_sameFailsWithFormat() {
    // Use case: notEqualTo fails when the body equals the given string, with a message showing both values.
    var asserter = asserterFor("Hello");
    expectAssertionError(() -> asserter.notEqualTo("Hello"),
        "Body unexpectedly matches - did not expect [Hello] but found [Hello]");
  }

  @Test
  public void rebody_overridesPreviousBytes() {
    // Use case: After body() is called again on a reused asserter, assertions see only the new body.
    var asserter = asserterFor("first");
    asserter.equalTo("first");

    asserter.body("second".getBytes(StandardCharsets.UTF_8));
    asserter.equalTo("second")
            .doesNotContain("first");
  }

  @Test
  public void utf8Decoding_handlesNonASCII() {
    // Use case: UTF-8 body bytes with non-ASCII characters decode back to the original string.
    String original = "café — 日本語";
    var asserter = new StringBodyAsserter();
    asserter.body(original.getBytes(StandardCharsets.UTF_8));
    asserter.equalTo(original)
            .contains("café")
            .contains("日本語");
  }

  private StringBodyAsserter asserterFor(String body) {
    var asserter = new StringBodyAsserter();
    asserter.body(body.getBytes(StandardCharsets.UTF_8));
    return asserter;
  }

  private void expectAssertionError(Runnable runnable, String expectedMessageFragment) {
    try {
      runnable.run();
      fail("Expected an AssertionError but none was thrown");
    } catch (AssertionError e) {
      String message = e.getMessage();
      assertNotNull(message, "AssertionError message must not be null");
      assertTrue(message.contains(expectedMessageFragment),
          "AssertionError message [" + message + "] does not contain expected fragment ["
              + expectedMessageFragment + "]");
    }
  }
}
