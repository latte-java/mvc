/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.test;

import module java.base;
import module org.lattejava.web;
import module org.testng;

import java.nio.file.Files;

import org.lattejava.web.test.json.*;

import static org.testng.Assert.*;

/**
 * Tests for {@link JSONBodyAsserter#equalToFile(Path, Object...)}. The expected files are checked in under
 * {@code src/test/projects/json-body-asserter}. Tests that generate or rewrite a file work on copies under
 * {@code build/test-scratch} so the checked-in files are never touched. Every test uses one of the two nested
 * subclasses that pin the CI detection, so the suite never depends on the real {@code CI} environment variable.
 */
public class JSONBodyAsserterFileTest {
  private static final Path PROJECT_DIR = Path.of("src/test/projects/json-body-asserter");
  private static final Path SCRATCH_DIR = Path.of("build/test-scratch/json-body-asserter");

  @DataProvider
  public static Object[][] updateModeStructuralChanges() {
    return new Object[][]{
        // A key only in the body is added and a key only in the file is dropped.
        {"""
            {"id": "${anyString}", "old": 1}""",
         """
            {"id": "a", "new": 2}""",
         """
            {
              "id": "${anyString}",
              "new": 2
            }
            """},
        // Elements past the end of the file's array are written literally.
        {"""
            {"items": ["${anyString}"]}""",
         """
            {"items": ["a", "b"]}""",
         """
            {
              "items": [
                "${anyString}",
                "b"
              ]
            }
            """},
        // Elements past the end of the body's array are dropped.
        {"""
            {"items": ["${anyString}", "x", "y"]}""",
         """
            {"items": ["a"]}""",
         """
            {
              "items": [
                "${anyString}"
              ]
            }
            """},
        // An object that became an array is replaced by the array.
        {"""
            {"data": {"id": "${anyString}"}}""",
         """
            {"data": ["a"]}""",
         """
            {
              "data": [
                "a"
              ]
            }
            """},
        // An array that became a scalar is replaced by the scalar.
        {"""
            {"data": ["${anyString}"]}""",
         """
            {"data": "a"}""",
         """
            {
              "data": "a"
            }
            """},
        // A token whose value became an object is replaced by the object.
        {"""
            {"data": "${anyString}"}""",
         """
            {"data": {"id": "a"}}""",
         """
            {
              "data": {
                "id": "a"
              }
            }
            """},
    };
  }

  private static Path fixture(String name) {
    return PROJECT_DIR.resolve(name);
  }

  /**
   * Copies a fixture into the scratch directory so a test can rewrite it.
   */
  private static Path scratchCopy(String name) throws IOException {
    Path copy = SCRATCH_DIR.resolve(name);
    Files.copy(fixture(name), copy, StandardCopyOption.REPLACE_EXISTING);
    return copy;
  }

  @DataProvider
  public static Object[][] malformedFiles() {
    return new Object[][]{
        // Range placeholders.
        {"malformed/missing-brackets.json",
            "Malformed range in token [${anyNumber:0:100}] in the expected JSON file [{{file}}]"},
        {"malformed/empty-bounds.json",
            "Malformed range in token [${anyNumber:[:]}] in the expected JSON file [{{file}}]: at least one bound is required"},
        {"malformed/min-exceeds-max.json",
            "Invalid range in token [${anyNumber:[100:0]}] in the expected JSON file [{{file}}]: the minimum exceeds the maximum"},
        {"malformed/negative-string-bound.json",
            "Invalid range bound [-1] in token [${anyString:[-1:5]}] in the expected JSON file [{{file}}]"},
        {"malformed/instant-colon-separator.json",
            "Malformed range in token [${anyInstant:[2026-01-01T00:00:00Z:2026-12-31T00:00:00Z]}] in the expected JSON file [{{file}}]"},
        {"malformed/instant-invalid-bound.json",
            "Invalid range bound [not-an-instant] in token [${anyInstant:[not-an-instant/2026-12-31T00:00:00Z]}] in the expected JSON file [{{file}}]"},
        {"malformed/boolean-with-range.json",
            "Malformed token [${anyBoolean:[0:1]}] in the expected JSON file [{{file}}]"},
        {"malformed/invalid-regex.json",
            "Invalid regular expression in token [${regex:(}] in the expected JSON file [{{file}}]: Unclosed group near index 1\n("},
        // Tokens embedded in a longer string.
        {"malformed/embedded-parameterized.json",
            "Placeholder token [${anyNumber}] must be the entire string node in the expected JSON file [{{file}}]"},
        {"malformed/embedded-malformed-token.json", "Malformed token [${a-b}] in the expected JSON file [{{file}}]"},
        {"embedded-substitution.json", "Unknown token [${port}] in the expected JSON file [{{file}}]"},
        {"malformed/unterminated-token.json", "Unterminated token [${port] in the expected JSON file [{{file}}]"},
        // Files that can't be read or parsed.
        {"malformed", "Could not read the expected JSON file [{{file}}]: Is a directory"},
        {"malformed/invalid-json.json",
            "Could not parse [{{file}}] as JSON: Unexpected character [}] at path [$.v.name] position [15]"}
    };
  }

  @Test
  public void equalToFile_anyBooleanPlaceholder() {
    // Use case: An ${anyBoolean} placeholder matches either JSON boolean and rejects a string.
    Path file = fixture("any-boolean.json");

    asserterFor("""
        { "flag": true }
        """).equalToFile(file);
    asserterFor("""
        { "flag": false }
        """).equalToFile(file);

    // A string that reads like a boolean doesn't match.
    var asserter = asserterFor("""
        { "flag": "true" }
        """);
    expectMismatch(asserter, file,
        """
        {
          "flag": "${anyBoolean}"
        }""",
        """
        {
          "flag": "true"
        }""");
  }

  @Test
  public void equalToFile_anyInstantPlaceholder() {
    // Use case: An ${anyInstant} placeholder matches a string that Instant.parse accepts and rejects one it can't
    // parse.
    Path file = fixture("any-instant.json");

    asserterFor("""
        { "created": "2026-08-14T12:34:56Z" }
        """).equalToFile(file);

    // Not parseable by Instant.parse.
    var asserter = asserterFor("""
        { "created": "2026-08-14 12:34:56" }
        """);
    expectMismatch(asserter, file,
        """
        {
          "created": "${anyInstant}"
        }""",
        """
        {
          "created": "2026-08-14 12:34:56"
        }""");
  }

  @Test
  public void equalToFile_anyInstantRange() {
    // Use case: An ${anyInstant} range matches instants inside it or on either inclusive bound and rejects instants
    // outside it. An open start accepts any instant up to the end.
    Path file = fixture("any-instant-range.json");

    asserterFor("""
        { "created": "2026-08-15T12:00:00Z" }
        """).equalToFile(file);

    // Bounds are inclusive.
    asserterFor("""
        { "created": "2026-01-01T00:00:00Z" }
        """).equalToFile(file);
    asserterFor("""
        { "created": "2026-12-31T23:59:59Z" }
        """).equalToFile(file);

    // Instants just outside either bound fail.
    var before = asserterFor("""
        { "created": "2025-12-31T23:59:59Z" }
        """);
    expectMismatch(before, file,
        """
        {
          "created": "${anyInstant:[2026-01-01T00:00:00Z/2026-12-31T23:59:59Z]}"
        }""",
        """
        {
          "created": "2025-12-31T23:59:59Z"
        }""");

    var after = asserterFor("""
        { "created": "2027-01-01T00:00:00Z" }
        """);
    expectMismatch(after, file,
        """
        {
          "created": "${anyInstant:[2026-01-01T00:00:00Z/2026-12-31T23:59:59Z]}"
        }""",
        """
        {
          "created": "2027-01-01T00:00:00Z"
        }""");

    // An open start accepts any instant up to the end bound.
    Path openStart = fixture("any-instant-open-start.json");
    asserterFor("""
        { "created": "1999-01-01T00:00:00Z" }
        """).equalToFile(openStart);

    var late = asserterFor("""
        { "created": "2030-01-01T00:00:00Z" }
        """);
    expectMismatch(late, openStart,
        """
        {
          "created": "${anyInstant:[/2026-12-31T23:59:59Z]}"
        }""",
        """
        {
          "created": "2030-01-01T00:00:00Z"
        }""");
  }

  @Test
  public void equalToFile_anyNumberPlaceholder() {
    // Use case: An ${anyNumber} placeholder matches integers and decimals and rejects a numeric string.
    Path file = fixture("any-number.json");

    asserterFor("""
        { "count": 42 }
        """).equalToFile(file);
    asserterFor("""
        { "count": 3.14 }
        """).equalToFile(file);

    // A numeric string isn't a JSON number.
    var asserter = asserterFor("""
        { "count": "42" }
        """);
    expectMismatch(asserter, file,
        """
        {
          "count": "${anyNumber}"
        }""",
        """
        {
          "count": "42"
        }""");
  }

  @Test
  public void equalToFile_anyNumberRange() {
    // Use case: An ${anyNumber} range matches integers and decimals inside it or on either inclusive bound and rejects
    // values outside it and strings. An open end accepts any number from the start up.
    Path file = fixture("any-number-range.json");

    asserterFor("""
        { "count": 42 }
        """).equalToFile(file);
    asserterFor("""
        { "count": 99.5 }
        """).equalToFile(file);

    // Bounds are inclusive.
    asserterFor("""
        { "count": -10 }
        """).equalToFile(file);
    asserterFor("""
        { "count": 100 }
        """).equalToFile(file);

    // Values just outside either bound fail.
    var low = asserterFor("""
        { "count": -10.5 }
        """);
    expectMismatch(low, file,
        """
        {
          "count": "${anyNumber:[-10:100]}"
        }""",
        """
        {
          "count": -10.5
        }""");

    var high = asserterFor("""
        { "count": 101 }
        """);
    expectMismatch(high, file,
        """
        {
          "count": "${anyNumber:[-10:100]}"
        }""",
        """
        {
          "count": 101
        }""");

    // A string is not a number, even if its text form is in range.
    var string = asserterFor("""
        { "count": "42" }
        """);
    expectMismatch(string, file,
        """
        {
          "count": "${anyNumber:[-10:100]}"
        }""",
        """
        {
          "count": "42"
        }""");

    // An open end accepts any number at or above the start bound.
    Path openEnd = fixture("any-number-open-end.json");
    asserterFor("""
        { "count": 123456 }
        """).equalToFile(openEnd);

    var negative = asserterFor("""
        { "count": -1 }
        """);
    expectMismatch(negative, openEnd,
        """
        {
          "count": "${anyNumber:[0:]}"
        }""",
        """
        {
          "count": -1
        }""");
  }

  @Test
  public void equalToFile_anyStringPlaceholder() {
    // Use case: An ${anyString} placeholder matches a JSON string and rejects a number.
    Path file = fixture("any-string.json");

    asserterFor("""
        { "name": "Jane" }
        """).equalToFile(file);

    // A JSON number is not a string.
    var asserter = asserterFor("""
        { "name": 42 }
        """);
    expectMismatch(asserter, file,
        """
        {
          "name": "${anyString}"
        }""",
        """
        {
          "name": 42
        }""");
  }

  @Test
  public void equalToFile_anyStringRange() {
    // Use case: An ${anyString} range bounds the string's length inclusively, so lengths outside it and numbers fail.
    // An open start accepts any string up to the end bound, including empty.
    Path file = fixture("any-string-range.json");

    asserterFor("""
        { "name": "abc" }
        """).equalToFile(file);
    asserterFor("""
        { "name": "ab" }
        """).equalToFile(file);
    asserterFor("""
        { "name": "abcde" }
        """).equalToFile(file);

    // Lengths just outside either bound fail.
    var tooShort = asserterFor("""
        { "name": "a" }
        """);
    expectMismatch(tooShort, file,
        """
        {
          "name": "${anyString:[2:5]}"
        }""",
        """
        {
          "name": "a"
        }""");

    var tooLong = asserterFor("""
        { "name": "abcdef" }
        """);
    expectMismatch(tooLong, file,
        """
        {
          "name": "${anyString:[2:5]}"
        }""",
        """
        {
          "name": "abcdef"
        }""");

    // A number is not a string, even if its text form's length is in range.
    var number = asserterFor("""
        { "name": 123 }
        """);
    expectMismatch(number, file,
        """
        {
          "name": "${anyString:[2:5]}"
        }""",
        """
        {
          "name": 123
        }""");

    // An open start accepts any string up to the end bound, including empty.
    Path openStart = fixture("any-string-open-start.json");
    asserterFor("""
        { "name": "" }
        """).equalToFile(openStart);

    var overflow = asserterFor("""
        { "name": "abcd" }
        """);
    expectMismatch(overflow, openStart,
        """
        {
          "name": "${anyString:[:3]}"
        }""",
        """
        {
          "name": "abcd"
        }""");
  }

  @Test
  public void equalToFile_anyUUIDPlaceholder() {
    // Use case: An ${anyUUID} placeholder matches a UUID string and rejects a string that isn't one.
    Path file = fixture("any-uuid.json");

    asserterFor("""
        { "id": "%s" }
        """.formatted(UUID.randomUUID())).equalToFile(file);

    var asserter = asserterFor("""
        { "id": "not-a-uuid" }
        """);
    expectMismatch(asserter, file,
        """
        {
          "id": "${anyUUID}"
        }""",
        """
        {
          "id": "not-a-uuid"
        }""");
  }

  @Test
  public void equalToFile_arrayOrderIsAlwaysPositional() {
    // Use case: equalToFile compares arrays by position even when unordered arrays are enabled.
    Path file = fixture("array-order.json");

    // A reordered array fails because equalToFile ignores the unorderedArrays setting.
    var asserter = asserterFor("""
        { "tags": ["c", "b", "a"] }
        """).unorderedArrays(true);
    expectMismatch(asserter, file,
        """
        {
          "tags": [
            "a",
            "b",
            "c"
          ]
        }""",
        """
        {
          "tags": [
            "c",
            "b",
            "a"
          ]
        }""");

    // The same asserter with the elements in file order matches.
    asserter.body("""
        { "tags": ["a", "b", "c"] }
        """.getBytes(StandardCharsets.UTF_8));
    asserter.equalToFile(file);
  }

  @Test
  public void equalToFile_bootstrapEscapesLiteralDollarBrace() throws IOException {
    // Use case: A file generated from a body containing literal ${ text escapes it, so the generated file matches on
    // the next call.
    Path file = SCRATCH_DIR.resolve("escaped.json");
    var asserter = asserterFor("""
        { "message": "Use ${name} to interpolate" }
        """);

    // The first call fails and generates the file.
    var error = expectThrows(AssertionError.class, () -> asserter.equalToFile(file));
    assertEquals(error.getMessage(), "The expected JSON file [" + file + "] did not exist, so it was generated from " +
        "the actual response. Review the file and commit it.");

    // The literal ${ in the actual response must be escaped in the generated file so it is not read as a token.
    String content = Files.readString(file);
    assertTrue(content.contains("$${name}"),
        "Generated file [" + content + "] should escape the literal token text as [$${name}]");
    asserter.equalToFile(file);
  }

  @Test
  public void equalToFile_bootstrapOnCIFailsWithoutWriting() {
    // Use case: On CI, a missing expected file fails the assertion and isn't generated.
    Path file = SCRATCH_DIR.resolve("missing.json");
    var asserter = ciAsserterFor("""
        { "name": "Jane" }
        """);

    // The call fails without generating the file because this is a CI run.
    var error = expectThrows(AssertionError.class, () -> asserter.equalToFile(file));
    assertEquals(error.getMessage(), "The expected JSON file [" + file + "] does not exist and expected files are " +
        "never generated in CI. Generate the file locally, review it, and commit it.");
    assertTrue(Files.notExists(file), "On CI a missing expected file must never be generated");
  }

  @Test
  public void equalToFile_bootstrapWritesMissingFile() throws IOException {
    // Use case: Off CI, a missing expected file fails the first call with its path in the message and is generated as
    // pretty-printed JSON that matches on the next call.
    Path file = SCRATCH_DIR.resolve("golden").resolve("response.json");
    var asserter = asserterFor("""
        { "user": { "name": "Jane", "age": 33 } }
        """);

    // The first call fails, names the file, and generates it along with its directory.
    var error = expectThrows(AssertionError.class, () -> asserter.equalToFile(file));
    assertEquals(error.getMessage(), "The expected JSON file [" + file + "] did not exist, so it was generated from " +
        "the actual response. Review the file and commit it.");
    assertTrue(Files.exists(file), "Bootstrap should have generated the expected file");

    // The generated file is pretty-printed and ends with a newline.
    String content = Files.readString(file);
    assertTrue(content.endsWith("\n"), "Generated file should end with a newline");
    assertTrue(content.contains("\n  \"user\""), "Generated file should be pretty-printed with a 2-space indent");

    // The generated file matches the response it was generated from.
    asserter.equalToFile(file);
  }

  @Test
  public void equalToFile_embeddedSubstitutionInterpolates() {
    // Use case: A substitution token embedded in a longer string is interpolated with the supplied value.
    asserterFor("""
        { "url": "http://localhost:9012/" }
        """).equalToFile(fixture("embedded-substitution.json"), "port", 9012);
  }

  @Test
  public void equalToFile_escapedDollarBraceMatchesLiteral() {
    // Use case: An escaped $${ in the expected file matches literal ${ text in the body without a substitution lookup.
    asserterFor("""
        { "message": "Use ${name} to interpolate" }
        """).equalToFile(fixture("escaped-dollar-brace.json"));
  }

  @Test
  public void equalToFile_exactMatchPasses() {
    // Use case: An expected file with no tokens matches a body with the same nested values of every JSON type.
    asserterFor("""
        {
          "user": {
            "name": "Jane",
            "age": 33,
            "active": true,
            "nickname": null,
            "tags": ["admin", "user"]
          }
        }
        """).equalToFile(fixture("exact-match.json"));
  }

  @Test
  public void equalToFile_extraFieldInActualFails() {
    // Use case: A body with a field the expected file lacks fails the assertion.
    var asserter = asserterFor("""
        { "name": "Jane", "extra": 1 }
        """);
    expectMismatch(asserter, fixture("name.json"),
        """
        {
          "name": "Jane"
        }""",
        """
        {
          "name": "Jane",
          "extra": 1
        }""");
  }

  @Test
  public void equalToFile_failureMessageContainsFilePath() {
    // Use case: A mismatch fails with a message that contains the expected file's path.
    Path file = fixture("name.json");
    var asserter = asserterFor("""
        { "name": "Bob" }
        """);
    expectMismatch(asserter, file,
        """
        {
          "name": "Jane"
        }""",
        """
        {
          "name": "Bob"
        }""");
  }

  @Test(dataProvider = "malformedFiles")
  public void equalToFile_malformedFile(String name, String message) {
    // Use case: Each kind of malformed expected file fails with a message that describes the problem and names the
    // file.
    Path file = fixture(name);
    var error = expectThrows(AssertionError.class, () -> asserterFor("{}").equalToFile(file));
    assertEquals(error.getMessage(), message.replace("{{file}}", file.toString()));
  }

  @Test
  public void equalToFile_missingFieldInActualFails() {
    // Use case: A body missing a field that the expected file has fails the assertion.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);
    expectMismatch(asserter, fixture("name-and-email.json"),
        """
        {
          "name": "Jane",
          "email": "jane@example.com"
        }""",
        """
        {
          "name": "Jane"
        }""");
  }

  @Test
  public void equalToFile_nonStringSubstitutionNameThrows() {
    // Use case: A substitution name that isn't a String throws IllegalArgumentException.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);
    var e = expectThrows(IllegalArgumentException.class, () -> asserter.equalToFile(fixture("name.json"), 42, "value"));
    assertEquals(e.getMessage(), "Substitution name at index [0] must be a String but was [42]");
  }

  @Test
  public void equalToFile_objectKeyOrderIgnored() {
    // Use case: Object key order is ignored, so a body with its keys in a different order matches.
    asserterFor("""
        { "a": 1, "b": 2, "c": 3 }
        """).equalToFile(fixture("object-key-order.json"));
  }

  @Test
  public void equalToFile_oddSubstitutionCountThrows() {
    // Use case: A substitution name with no value throws IllegalArgumentException.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);
    var e = expectThrows(IllegalArgumentException.class, () -> asserter.equalToFile(fixture("name.json"), "lonely"));
    assertEquals(e.getMessage(), "substitutions must be name/value pairs but [1] arguments were provided");
  }

  @Test
  public void equalToFile_placeholderFailsForJSONNull() {
    // Use case: A placeholder doesn't match JSON null.
    var asserter = asserterFor("""
        { "id": null }
        """);
    expectMismatch(asserter, fixture("any-string-id.json"),
        """
        {
          "id": "${anyString}"
        }""",
        """
        {
          "id": null
        }""");
  }

  @Test
  public void equalToFile_placeholderFailsForMissingKey() {
    // Use case: A placeholder doesn't match an absent key.
    var asserter = asserterFor("{}");
    expectMismatch(asserter, fixture("any-string-id.json"),
        """
        {
          "id": "${anyString}"
        }""",
        """
        {}""");
  }

  @Test
  public void equalToFile_regexPlaceholder() {
    // Use case: A ${regex} placeholder matches only when the pattern matches the whole value, and brace quantifiers and
    // JSON-escaped backslashes in the pattern work.
    Path file = fixture("regex.json");

    asserterFor("""
        { "code": "abc-123" }
        """).equalToFile(file);

    // A value that doesn't fit the pattern fails.
    var wrong = asserterFor("""
        { "code": "ab-123" }
        """);
    expectMismatch(wrong, file,
        """
        {
          "code": "${regex:[a-z]{3}-\\\\d{3}}"
        }""",
        """
        {
          "code": "ab-123"
        }""");

    // A value that matches only as a prefix fails.
    var partial = asserterFor("""
        { "code": "abc-1234" }
        """);
    expectMismatch(partial, file,
        """
        {
          "code": "${regex:[a-z]{3}-\\\\d{3}}"
        }""",
        """
        {
          "code": "abc-1234"
        }""");
  }

  @Test
  public void equalToFile_substitutionReplacesWholeNodeTyped() {
    // Use case: A string node that's exactly one substitution token takes the JSON type of the supplied value.
    UUID id = UUID.randomUUID();

    // Booleans, numbers, and UUIDs each match their own JSON form.
    asserterFor("""
        {
          "active": true,
          "count": 42,
          "id": "%s"
        }
        """.formatted(id)).equalToFile(fixture("substitution-typed.json"), "active", true, "count", 42, "id", id);
  }

  @Test
  public void equalToFile_typeMismatchFails() {
    // Use case: A body value whose JSON type differs from the expected file's fails the assertion.
    var asserter = asserterFor("""
        { "n": "1" }
        """);
    expectMismatch(asserter, fixture("type-mismatch.json"),
        """
        {
          "n": 1
        }""",
        """
        {
          "n": "1"
        }""");
  }

  @Test
  public void equalToFile_unknownTokenFails() {
    // Use case: A token that's neither a known placeholder nor a supplied substitution fails with a message that names
    // it.
    var asserter = asserterFor("""
        { "id": "abc" }
        """);
    Path file = fixture("unknown-token.json");
    var error = expectThrows(AssertionError.class, () -> asserter.equalToFile(file));
    assertEquals(error.getMessage(), "Unknown token [${anyGuid}] in the expected JSON file [" + file + "]");
  }

  @Test
  public void equalToFile_unusedSubstitutionFails() {
    // Use case: A supplied substitution that the expected file never references fails with a message that names it.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);
    Path file = fixture("name.json");
    var error = expectThrows(AssertionError.class, () -> asserter.equalToFile(file, "orphan", 1));
    assertEquals(error.getMessage(), "Unused substitutions [orphan] were never referenced in the expected JSON file [" +
        file + "]");
  }

  @Test
  public void equalToFile_updateModeOnCIFailsWithoutWriting() throws IOException {
    // Use case: On CI, update mode still fails a mismatch and leaves the expected file unchanged.
    Path file = scratchCopy("update-mode-ci.json");
    String before = Files.readString(file);
    var asserter = ciAsserterFor("""
        { "version": "1.0.0" }
        """);

    System.setProperty("latte.web.json.update", "true");
    try {
      var error = expectThrows(AssertionError.class, () -> asserter.equalToFile(file));
      assertEquals(error.getMessage(), "The system property [latte.web.json.update] must not be set in CI");
    } finally {
      System.clearProperty("latte.web.json.update");
    }

    assertEquals(Files.readString(file), before, "On CI the update flag must never rewrite the expected file");
  }

  @Test
  public void equalToFile_updateModeRewritesFilePreservingTokens() throws IOException {
    // Use case: Off CI, update mode passes a mismatch and rewrites the expected file from the body while keeping tokens
    // and placeholders that still match.
    UUID id = UUID.randomUUID();
    Path file = scratchCopy("update-mode.json");
    var asserter = asserterFor("""
        {
          "created": "2026-08-14T12:00:00Z",
          "id": "%s",
          "url": "http://localhost:9012/",
          "version": "1.0.0"
        }
        """.formatted(id));

    System.setProperty("latte.web.json.update", "true");
    try {
      // One field is stale, but update mode rewrites the file and passes.
      asserter.equalToFile(file, "id", id, "port", 9012);
    } finally {
      System.clearProperty("latte.web.json.update");
    }

    // Matching tokens are kept and the stale value is replaced.
    String content = Files.readString(file);
    assertTrue(content.contains("${id}"), "Substitution token whose value still matches must be preserved");
    assertTrue(content.contains("${anyInstant}"), "Placeholder that still matches must be preserved");
    assertTrue(content.contains("http://localhost:${port}/"),
        "Template string whose interpolation still matches must be preserved");
    assertTrue(content.contains("1.0.0"), "Stale value must be rewritten from the actual response");
    assertFalse(content.contains("0.9.0"), "Stale value must no longer appear in the rewritten file");
  }

  @Test(dataProvider = "updateModeStructuralChanges")
  public void equalToFile_updateModeRewritesStructuralChanges(String before, String body, String after) throws IOException {
    // Use case: Off CI, update mode rewrites a file whose keys, array lengths or container types no longer match the
    // body, writing the body's structure while keeping tokens at positions that still exist and still match.
    Path file = SCRATCH_DIR.resolve("update-structure.json");
    Files.writeString(file, before);

    System.setProperty("latte.web.json.update", "true");
    try {
      asserterFor(body).equalToFile(file);
    } finally {
      System.clearProperty("latte.web.json.update");
    }

    assertEquals(Files.readString(file), after);
  }

  /**
   * Starts each test with an empty scratch directory so generated files never exist beforehand.
   */
  @BeforeMethod
  public void setUp() throws IOException {
    if (Files.exists(SCRATCH_DIR)) {
      try (var stream = Files.walk(SCRATCH_DIR)) {
        stream.sorted(Comparator.reverseOrder()).forEach(path -> {
          try {
            Files.delete(path);
          } catch (IOException ignored) {
          }
        });
      }
    }
    Files.createDirectories(SCRATCH_DIR);
  }

  private JSONBodyAsserter asserterFor(String json) {
    var asserter = new NonCIAsserter();
    asserter.body(json.getBytes(StandardCharsets.UTF_8));
    return asserter;
  }

  private JSONBodyAsserter ciAsserterFor(String json) {
    var asserter = new CIAsserter();
    asserter.body(json.getBytes(StandardCharsets.UTF_8));
    return asserter;
  }

  /**
   * Asserts that the asserter fails against the file with the full mismatch message, given the pretty-printed expected
   * and actual JSON.
   */
  private void expectMismatch(JSONBodyAsserter asserter, Path file, String expected, String actual) {
    var error = expectThrows(AssertionError.class, () -> asserter.equalToFile(file));
    assertEquals(error.getMessage(), "JSON body does not match the expected file [" + file + "] - expected [" +
        expected + "] but found [" + actual + "]");
  }

  private static class CIAsserter extends JSONBodyAsserter {
    @Override
    protected boolean ci() {
      return true;
    }
  }

  private static class NonCIAsserter extends JSONBodyAsserter {
    @Override
    protected boolean ci() {
      return false;
    }
  }
}
