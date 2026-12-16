/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.test;

import module java.base;
import module org.lattejava.web;
import module org.testng;

import org.lattejava.json.*;
import org.lattejava.web.test.json.*;
import org.lattejava.web.tests.test.internal.*;

import static org.testng.Assert.*;

@Test
public class JSONBodyAsserterTest {
  @Test
  public void equalToObject_failsOnDifferentValue() {
    // Use case: equalTo(Object) fails when a Map has a different value than the body.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);

    expectAssertionError(() -> asserter.equalTo(Map.of("name", "Bob")),
        "JSON body does not match");
  }

  @Test
  public void equalToObject_listMatchesArrayInAnyOrder() {
    // Use case: A Java List matches a JSON array with the same elements in any order and fails when an element differs.
    var asserter = asserterFor("""
        [1, 2, 3]
        """);

    asserter.equalTo(List.of(1, 2, 3));
    asserter.equalTo(List.of(3, 2, 1));

    // Different content still fails (size matches but elements differ).
    expectAssertionError(() -> asserter.equalTo(List.of(1, 2, 4)),
        "JSON body does not match");
  }

  @Test
  public void equalToObject_annotated() {
    // Use case: equalTo with a @JSON record's fromJSON passes for an equal record and fails when a field differs.
    var asserter = asserterFor("""
        {"name": "John", "age": 42}
        """);

    asserter.equalTo(TestAnnotated::fromJSON, new TestAnnotated("John", 42));
    expectAssertionError(() -> asserter.equalTo(TestAnnotated::fromJSON, new TestAnnotated("John", 43)),
        "JSON did not match the expected object");
  }

  @Test
  public void equalToObject_listOfPOJOsOrderInsensitive() {
    // Use case: A List of POJOs matches a JSON array of objects even when the list is in a different order.
    var asserter = asserterFor("""
        [
          { "city": "Boulder", "zip": "80301" },
          { "city": "Denver",  "zip": "80202" }
        ]
        """);

    // POJOs supplied in the opposite order from the JSON. Since arrays compare as multisets, this still matches.
    asserter.equalTo(List.of(
        new POJOAddress("Denver", "80202"),
        new POJOAddress("Boulder", "80301")));
  }

  @Test
  public void equalToObject_mapMatchesObject() {
    // Use case: A Map matches a JSON object regardless of key order.
    var asserter = asserterFor("""
        { "name": "Jane", "age": 33 }
        """);

    // Map.of order is unspecified, but JSON object equality ignores key order so this still passes.
    asserter.equalTo(Map.of("name", "Jane", "age", 33));
  }

  @Test
  public void equalToObject_nestedMapAndListReorderedKeys() {
    // Use case: A tree of nested Maps and a List matches the body even when the inner maps use a different key order.
    var asserter = asserterFor("""
        {
          "user": {
            "id": 7,
            "tags": ["admin", "user"],
            "profile": {
              "name": "Jane",
              "email": "jane@example.com"
            }
          }
        }
        """);

    // Build the expected tree with deliberately-different insertion order on the inner objects.
    var profile = new LinkedHashMap<String, Object>();
    profile.put("email", "jane@example.com");
    profile.put("name", "Jane");
    var user = new LinkedHashMap<String, Object>();
    user.put("profile", profile);
    user.put("tags", List.of("admin", "user"));
    user.put("id", 7);
    asserter.equalTo(Map.of("user", user));
  }

  @Test
  public void equalToObject_nestedPOJO() {
    // Use case: A POJO with a nested POJO matches a body whose keys are in a different order than the declared fields.
    var asserter = asserterFor("""
        {
          "address": { "city": "Boulder", "zip": "80301" },
          "name": "Jane",
          "age": 33
        }
        """);

    // JSON object equality ignores key order, so POJO field order is irrelevant.
    asserter.equalTo(new POJOUser("Jane", 33, new POJOAddress("Boulder", "80301")));
  }

  @Test
  public void equalToObject_nestedRecord() {
    // Use case: A record containing another record matches a body whose nested object has reordered keys.
    var asserter = asserterFor("""
        {
          "name": "Jane",
          "age": 33,
          "address": { "zip": "80301", "city": "Boulder" }
        }
        """);

    asserter.equalTo(new TestUser("Jane", 33, new TestAddress("Boulder", "80301")));
  }

  @Test
  public void equalToObject_nullForJSONNull() {
    // Use case: A Java null passed to equalTo(Object) matches a JSON null body.
    var asserter = asserterFor("null");
    // Cast to Object so this routes to equalTo(Object), not the String overload (which would treat null as a JSON
    // document literal).
    asserter.equalTo((Object) null);
  }

  @Test
  public void equalToObject_pojoFailsForDifferentValues() {
    // Use case: equalTo fails when the POJO's values differ from the body.
    var asserter = asserterFor("""
        { "city": "Boulder", "zip": "80301" }
        """);

    expectAssertionError(() -> asserter.equalTo(new POJOAddress("Denver", "80202")),
        "JSON body does not match");
  }

  @Test
  public void equalToObject_pojoMatchesJSONIgnoringKeyOrder() {
    // Use case: A POJO matches a body whose keys are in a different order than its declared fields.
    var asserter = asserterFor("""
        { "zip": "80301", "city": "Boulder" }
        """);

    // POJO fields are declared (city, zip); JSON has them in (zip, city) order. Should still match.
    asserter.equalTo(new POJOAddress("Boulder", "80301"));
  }

  @Test
  public void equalToObject_primitiveMatchesScalar() {
    // Use case: Java numbers, strings and booleans passed to equalTo(Object) match the equivalent bare JSON scalars.
    asserterFor("42").equalTo(42);
    // Cast steers the call to equalTo(Object); without it the String overload tries to parse "hello" as raw JSON.
    asserterFor("\"hello\"").equalTo((Object) "hello");
    asserterFor("true").equalTo(true);
  }

  @Test
  public void equalToObject_recordFailsForDifferentValues() {
    // Use case: equalTo fails when the record's values differ from the body.
    var asserter = asserterFor("""
        { "city": "Boulder", "zip": "80301" }
        """);

    expectAssertionError(() -> asserter.equalTo(new TestAddress("Denver", "80202")),
        "JSON body does not match");
  }

  @Test
  public void equalToObject_recordIgnoresJSONKeyOrder() {
    // Use case: A record matches a body whose keys are in a different order than its components.
    var asserter = asserterFor("""
        { "zip": "80301", "city": "Boulder" }
        """);

    asserter.equalTo(new TestAddress("Boulder", "80301"));
  }

  @Test
  public void equalToObject_recordMatchesJSON() {
    // Use case: A flat record matches a body with the same keys and values.
    var asserter = asserterFor("""
        { "city": "Boulder", "zip": "80301" }
        """);

    asserter.equalTo(new TestAddress("Boulder", "80301"));
  }

  @Test
  public void equalToObject_recordWithListOfRecordsOrderInsensitive() {
    // Use case: A record's List of records matches the body's array even when the list is in a different order.
    var asserter = asserterFor("""
        {
          "id": "ord-1",
          "items": [
            { "sku": "A", "quantity": 1 },
            { "sku": "B", "quantity": 2 }
          ]
        }
        """);

    // Items supplied in reverse order; multiset semantics make this pass.
    asserter.equalTo(new TestOrder("ord-1", List.of(new TestItem("B", 2), new TestItem("A", 1))));
  }

  @Test
  public void equalToObject_recordWithReorderedNestedFields() {
    // Use case: A record matches a body whose top-level and nested keys are ordered differently than its components.
    var asserter = asserterFor("""
        {
          "address": { "zip": "80301", "city": "Boulder" },
          "age": 33,
          "name": "Jane"
        }
        """);

    asserter.equalTo(new TestUser("Jane", 33, new TestAddress("Boulder", "80301")));
  }

  @Test
  public void equalTo_arrayDuplicatesUseMultisetSemantics() {
    // Use case: Arrays with duplicates compare as multisets: any ordering of the same elements matches, and a same-size
    // array with different counts fails.
    var asserter = asserterFor("""
        { "values": [1, 1, 2] }
        """);

    // Same multiset (one 2 and two 1s, regardless of order).
    asserter.equalTo("""
        { "values": [1, 2, 1] }
        """);
    asserter.equalTo("""
        { "values": [2, 1, 1] }
        """);

    // Different multiset: same size, but counts differ.
    expectAssertionError(() -> asserter.equalTo("""
        { "values": [1, 2, 2] }
        """), "JSON body does not match");
  }

  @Test
  public void equalTo_arrayOrderIgnored() {
    // Use case: By default an array matches in any order, and an array with a different element fails.
    var asserter = asserterFor("""
        { "tags": ["a", "b", "c"] }
        """);

    // Original order matches.
    asserter.equalTo("""
        { "tags": ["a", "b", "c"] }
        """);

    // Reversed order also matches because arrays are compared as multisets.
    asserter.equalTo("""
        { "tags": ["c", "b", "a"] }
        """);

    // A truly different multiset still fails.
    expectAssertionError(() -> asserter.equalTo("""
        { "tags": ["a", "b", "d"] }
        """), "JSON body does not match");
  }

  @Test
  public void equalTo_arraySizeMismatchFails() {
    // Use case: equalTo fails when the expected array is shorter than the body's array.
    var asserter = asserterFor("""
        { "values": [1, 2, 3] }
        """);

    expectAssertionError(() -> asserter.equalTo("""
        { "values": [1, 2] }
        """), "JSON body does not match");
  }

  @Test
  public void equalTo_deeplyNestedReorderedKeys() {
    // Use case: Expected JSON with keys reordered at every level, including inside array objects, matches the body.
    var asserter = asserterFor("""
        {
          "user": {
            "id": 42,
            "profile": {
              "email": "user@example.com",
              "name": "Jane",
              "addresses": [
                { "city": "Boulder", "zip": "80301" },
                { "city": "Denver",  "zip": "80202" }
              ]
            }
          }
        }
        """);

    asserter.equalTo("""
        {
          "user": {
            "profile": {
              "addresses": [
                { "zip": "80301", "city": "Boulder" },
                { "zip": "80202", "city": "Denver" }
              ],
              "name": "Jane",
              "email": "user@example.com"
            },
            "id": 42
          }
        }
        """);
  }

  @Test
  public void equalTo_differentValueFails() {
    // Use case: equalTo fails with a message showing the expected JSON when one value differs.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);

    expectAssertionError(() -> asserter.equalTo("""
        { "name": "John" }
        """), "JSON body does not match - expected [");
  }

  @Test
  public void equalTo_extraKeyFails() {
    // Use case: equalTo fails when the body has a key the expected JSON lacks.
    var asserter = asserterFor("""
        { "a": 1, "b": 2 }
        """);

    expectAssertionError(() -> asserter.equalTo("""
        { "a": 1 }
        """), "JSON body does not match");
  }

  @Test
  public void equalTo_ignoresKeyOrder() {
    // Use case: Expected JSON with the same keys in a different order matches the body.
    var asserter = asserterFor("""
        { "a": 1, "b": 2, "c": 3 }
        """);

    asserter.equalTo("""
        { "c": 3, "a": 1, "b": 2 }
        """);
  }

  @Test
  public void equalTo_ignoresWhitespace() {
    // Use case: Pretty-printed expected JSON matches a compact body.
    var asserter = asserterFor("""
        {"a":1,"b":[1,2,3]}
        """);

    asserter.equalTo("""
        {
          "a" : 1,
          "b" : [ 1, 2, 3 ]
        }
        """);
  }

  @Test
  public void equalTo_invalidActualJSONFails() {
    // Use case: equalTo fails with a parse error naming the body when the response isn't valid JSON.
    var asserter = new JSONBodyAsserter();
    asserter.body("{ this is not json".getBytes(StandardCharsets.UTF_8));

    expectAssertionError(() -> asserter.equalTo("{}"), "Could not parse [body] as JSON");
  }

  @Test
  public void equalTo_invalidExpectedJSONFails() {
    // Use case: equalTo fails with a parse error naming the expected value when it isn't valid JSON.
    var asserter = asserterFor("{}");

    expectAssertionError(() -> asserter.equalTo("not json"), "Could not parse [expected] as JSON");
  }

  @Test
  public void equalTo_nestedArraysReorderedAtEveryLevel() {
    // Use case: Unordered array comparison applies at every level, so reordered outer and inner arrays still match.
    var asserter = asserterFor("""
        {
          "groups": [
            { "name": "admins", "members": [1, 2, 3] },
            { "name": "users",  "members": [4, 5, 6] }
          ]
        }
        """);

    // Outer array reordered, member arrays inside each object also reordered.
    asserter.equalTo("""
        {
          "groups": [
            { "name": "users",  "members": [6, 5, 4] },
            { "name": "admins", "members": [3, 1, 2] }
          ]
        }
        """);
  }

  @Test
  public void equalTo_nullBodyFails() {
    // Use case: equalTo fails with a null body message when the asserter is bound to a null body.
    var asserter = new JSONBodyAsserter();
    asserter.body(null);

    expectAssertionError(() -> asserter.equalTo("{}"), "JSON body for [body] is null");
  }

  @Test
  public void equalTo_numericTypesAreCompared() {
    // Use case: An integer in the body matches an equal integer and fails against an equal float.
    var asserter = asserterFor("""
        { "n": 1 }
        """);

    asserter.equalTo("""
        { "n": 1 }
        """);

    // JSON types are compared strictly, so an integer never equals a float.
    expectAssertionError(() -> asserter.equalTo("""
        { "n": 1.0 }
        """), "JSON body does not match");
  }

  @Test
  public void hasElement_arrayIndex() {
    // Use case: A pointer finds array elements by index, and an out-of-range index fails naming the pointer.
    var asserter = asserterFor("""
        { "items": ["red", "green", "blue"] }
        """);

    asserter.hasElement("/items/0")
            .hasElement("/items/2");

    expectAssertionError(() -> asserter.hasElement("/items/3"),
        "JSON body is missing element at pointer [/items/3]");
  }

  @Test
  public void hasElement_nestedPointer() {
    // Use case: Pointers walk through nested objects and arrays, and the calls chain.
    var asserter = asserterFor("""
        {
          "user": {
            "addresses": [
              { "city": "Boulder", "zip": "80301" }
            ]
          }
        }
        """);

    asserter.hasElement("/user")
            .hasElement("/user/addresses")
            .hasElement("/user/addresses/0")
            .hasElement("/user/addresses/0/city")
            .hasElement("/user/addresses/0/zip");
  }

  @Test
  public void hasElement_nullValueIsPresent() {
    // Use case: A key whose value is JSON null counts as a present element.
    var asserter = asserterFor("""
        { "deleted": null }
        """);

    asserter.hasElement("/deleted");
  }

  @Test
  public void hasElement_pointerEscapes() {
    // Use case: Pointers with RFC 6901 escapes find keys that contain tilde and slash characters.
    var asserter = asserterFor("""
        {
          "weird~name": 1,
          "path/with/slash": 2
        }
        """);

    asserter.hasElement("/weird~0name")
            .hasElement("/path~1with~1slash");
  }

  @Test
  public void hasElement_simplePointer() {
    // Use case: Single-segment pointers find top-level keys, and the calls chain.
    var asserter = asserterFor("""
        { "name": "Jane", "age": 33 }
        """);

    asserter.hasElement("/name")
            .hasElement("/age");
  }

  @Test
  public void hasElement_throwsForMissingPath() {
    // Use case: hasElement fails with a message naming the pointer when the key is absent.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);

    expectAssertionError(() -> asserter.hasElement("/missing"),
        "JSON body is missing element at pointer [/missing]");
  }

  @Test
  public void hasNoElement_succeedsForMissingPath() {
    // Use case: hasNoElement passes for an absent key and for a pointer that descends below a string value.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);

    asserter.hasNoElement("/missing")
            .hasNoElement("/name/typo");
  }

  @Test
  public void hasNoElement_throwsForExistingPath() {
    // Use case: hasNoElement fails with a message naming the pointer when the key exists.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);

    expectAssertionError(() -> asserter.hasNoElement("/name"),
        "JSON body unexpectedly contains element at pointer [/name]");
  }

  @Test
  public void hasValueObject_booleanMatches() {
    // Use case: hasValue with a Java boolean passes for the matching value and fails for the other, naming the pointer.
    var asserter = asserterFor("""
        { "active": true }
        """);

    asserter.hasValue("/active", true);

    expectAssertionError(() -> asserter.hasValue("/active", false),
        "JSON value at pointer [/active] does not match");
  }

  @Test
  public void hasValueObject_chainsAcrossPointers() {
    // Use case: Typed hasValue calls chain across pointers into nested objects and array elements.
    var asserter = asserterFor("""
        {
          "user": {
            "id": 7,
            "addresses": [
              { "city": "Boulder", "zip": "80301" },
              { "city": "Denver",  "zip": "80202" }
            ]
          }
        }
        """);

    asserter.hasValue("/user/id", 7)
            .hasValue("/user/addresses/0/city", "Boulder")
            .hasValue("/user/addresses/1/zip", "80202");
  }

  @Test
  public void hasValueObject_doubleMatches() {
    // Use case: hasValue with a Java double matches an equal JSON decimal number.
    var asserter = asserterFor("""
        { "price": 9.99 }
        """);

    asserter.hasValue("/price", 9.99);
  }

  @Test
  public void hasValueObject_intMatches() {
    // Use case: hasValue with an int passes for an equal JSON number and fails for a different one, naming the pointer.
    var asserter = asserterFor("""
        { "age": 33 }
        """);

    asserter.hasValue("/age", 33);

    expectAssertionError(() -> asserter.hasValue("/age", 34),
        "JSON value at pointer [/age] does not match");
  }

  @Test
  public void hasValueObject_nullMatchesExplicitNull() {
    // Use case: A null passed to the Object overload of hasValue matches an explicit JSON null.
    var asserter = asserterFor("""
        { "deleted": null }
        """);

    // Cast to Object so the call routes to the Object overload (otherwise null picks the more-specific String overload).
    asserter.hasValue("/deleted", (Object) null);
  }

  @Test
  public void hasValueObject_nullMatchesMissingPointer() {
    // Use case: The Object overload of hasValue treats an absent key as null, so null passes and a string fails.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);

    asserter.hasValue("/missing", (Object) null);

    expectAssertionError(() -> asserter.hasValue("/missing", (Object) "Jane"),
        "JSON value at pointer [/missing] does not match");
  }

  @Test
  public void hasValueObject_strictTypedComparison() {
    // Use case: The Object overload of hasValue compares JSON types strictly, so a string fails against a number.
    var asserter = asserterFor("""
        { "age": 33 }
        """);

    expectAssertionError(() -> asserter.hasValue("/age", (Object) "33"),
        "JSON value at pointer [/age] does not match");
  }

  @Test
  public void hasValueObject_stringRoutesToStringOverload() {
    // Use case: A String argument dispatches to the String overload of hasValue, which matches a number by text.
    var asserter = asserterFor("""
        { "age": 33 }
        """);

    asserter.hasValue("/age", "33");
  }

  @Test
  public void hasValue_booleanAsText() {
    // Use case: The String overload of hasValue matches a JSON boolean by its text form and fails for the other value.
    var asserter = asserterFor("""
        { "active": true }
        """);

    asserter.hasValue("/active", "true");

    expectAssertionError(() -> asserter.hasValue("/active", "false"),
        "JSON value at pointer [/active] does not match");
  }

  @Test
  public void hasValue_chainsAcrossPointers() {
    // Use case: String hasValue calls chain across pointers into nested objects and arrays, matching numbers by text.
    var asserter = asserterFor("""
        {
          "user": {
            "id": 7,
            "addresses": [
              { "city": "Boulder", "zip": "80301" },
              { "city": "Denver",  "zip": "80202" }
            ]
          }
        }
        """);

    asserter.hasValue("/user/id", "7")
            .hasValue("/user/addresses/0/city", "Boulder")
            .hasValue("/user/addresses/1/zip", "80202");
  }

  @Test
  public void hasValue_missingPointerActsAsNull() {
    // Use case: The String overload of hasValue treats an absent key as null, so null passes and a string fails.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);

    asserter.hasValue("/missing", null);

    expectAssertionError(() -> asserter.hasValue("/missing", "Jane"),
        "JSON value at pointer [/missing] does not match");
  }

  @Test
  public void hasValue_nullJSONValueIsNull() {
    // Use case: A null passed to the String overload of hasValue matches an explicit JSON null.
    var asserter = asserterFor("""
        { "deleted": null }
        """);

    asserter.hasValue("/deleted", null);
  }

  @Test
  public void hasValue_numberAsText() {
    // Use case: The String overload of hasValue matches a JSON number by its text form.
    var asserter = asserterFor("""
        { "age": 33 }
        """);

    asserter.hasValue("/age", "33");
  }

  @Test
  public void hasValue_stringExactMatch() {
    // Use case: hasValue passes for the exact string at the pointer and fails for a different one, naming the pointer.
    var asserter = asserterFor("""
        { "name": "Jane" }
        """);

    asserter.hasValue("/name", "Jane");

    expectAssertionError(() -> asserter.hasValue("/name", "Bob"),
        "JSON value at pointer [/name] does not match");
  }

  @Test
  public void rebody_clearsCachedTree() {
    // Use case: After body() is called again on a reused asserter, pointers resolve against the new payload only.
    var asserter = asserterFor("""
        { "first": 1 }
        """);
    asserter.hasElement("/first");

    // Re-binding to a new payload should invalidate the previously parsed tree.
    asserter.body("""
        { "second": 2 }
        """.getBytes(StandardCharsets.UTF_8));
    asserter.hasElement("/second")
            .hasNoElement("/first");
  }

  @Test
  public void unorderedArrays_constructorFalseEnforcesPositional() {
    // Use case: An asserter constructed with unordered arrays off compares by position, so a reversed array fails.
    var asserter = new JSONBodyAsserter(false);
    asserter.body("""
        { "tags": ["a", "b", "c"] }
        """.getBytes(StandardCharsets.UTF_8));

    // Same order matches.
    asserter.equalTo("""
        { "tags": ["a", "b", "c"] }
        """);

    // Reversed array no longer matches because positional comparison is in effect.
    expectAssertionError(() -> asserter.equalTo("""
        { "tags": ["c", "b", "a"] }
        """), "JSON body does not match");
  }

  @Test
  public void unorderedArrays_defaultIsTrue() {
    // Use case: The no-arg constructor treats arrays as unordered.
    var asserter = new JSONBodyAsserter();
    assertTrue(asserter.unorderedArrays(), "Default should treat arrays as unordered multisets");
  }

  @Test
  public void unorderedArrays_positionalAppliesToHasValue() {
    // Use case: Positional mode also applies to hasValue, so a reversed List fails against the array at the pointer.
    var asserter = new JSONBodyAsserter(false);
    asserter.body("""
        { "tags": ["a", "b", "c"] }
        """.getBytes(StandardCharsets.UTF_8));

    asserter.hasValue("/tags", List.of("a", "b", "c"));

    // Positional mode rejects the reordered list at the same pointer.
    expectAssertionError(() -> asserter.hasValue("/tags", List.of("c", "b", "a")),
        "JSON value at pointer [/tags] does not match");
  }

  @Test
  public void unorderedArrays_positionalRecursesIntoNestedArrays() {
    // Use case: Positional mode applies to arrays nested inside arrays, so reordering one inner array fails.
    var asserter = new JSONBodyAsserter(false);
    asserter.body("""
        { "matrix": [[1, 2], [3, 4]] }
        """.getBytes(StandardCharsets.UTF_8));

    // Same matrix layout matches.
    asserter.equalTo("""
        { "matrix": [[1, 2], [3, 4]] }
        """);

    // Reordering the inner array breaks positional comparison even though sizes match.
    expectAssertionError(() -> asserter.equalTo("""
        { "matrix": [[2, 1], [3, 4]] }
        """), "JSON body does not match");
  }

  @Test
  public void unorderedArrays_settable() {
    // Use case: Toggling unordered arrays on a live asserter switches between multiset and positional comparison, and
    // the getter reflects each change.
    var asserter = asserterFor("""
        { "tags": ["a", "b", "c"] }
        """);

    // Default (unordered): reversed arrays match.
    asserter.equalTo("""
        { "tags": ["c", "b", "a"] }
        """);

    // Switch to positional and the same comparison must now fail.
    asserter.unorderedArrays(false);
    assertFalse(asserter.unorderedArrays(), "Setter should reflect the new value");
    expectAssertionError(() -> asserter.equalTo("""
        { "tags": ["c", "b", "a"] }
        """), "JSON body does not match");

    // Switching back at runtime restores the multiset behavior.
    asserter.unorderedArrays(true);
    asserter.equalTo("""
        { "tags": ["c", "b", "a"] }
        """);
  }

  private JSONBodyAsserter asserterFor(String json) {
    var asserter = new JSONBodyAsserter();
    asserter.body(json.getBytes(StandardCharsets.UTF_8));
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

  public static class POJOAddress {
    public String city;
    public String zip;

    public POJOAddress(String city, String zip) {
      this.city = city;
      this.zip = zip;
    }
  }

  public static class POJOUser {
    public POJOAddress address;
    public int age;
    public String name;

    public POJOUser(String name, int age, POJOAddress address) {
      this.name = name;
      this.age = age;
      this.address = address;
    }
  }

  public record TestAddress(String city, String zip) {
  }

  public record TestItem(String sku, int quantity) {
  }

  public record TestOrder(String id, List<TestItem> items) {
  }

  public record TestUser(String name, int age, TestAddress address) {
  }

  @JSON
  public record TestAnnotated(String name, int age) {
    public static TestAnnotated fromJSON(byte[] bytes) {
      return TestAnnotatedJSON.fromJSON(bytes);
    }
  }
}
