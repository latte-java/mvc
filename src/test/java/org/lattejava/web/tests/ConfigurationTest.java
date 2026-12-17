/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests;

import module java.base;
import module org.testng;
import java.nio.file.Files;

import org.lattejava.web.Configuration;

import static org.testng.Assert.*;

/**
 * Tests the Configuration class against the properties files under {@code src/test/projects/configuration}.
 */
public class ConfigurationTest {
  private static final Path PROJECT_DIR = Path.of("src/test/projects/configuration");
  private static final Path APP = PROJECT_DIR.resolve("app.properties");
  private static final Path FIRST = PROJECT_DIR.resolve("first.properties");
  private static final Path SECOND = PROJECT_DIR.resolve("second.properties");

  @Test
  public void constructorWithFileAndRequiredSettings() {
    // Use case: A required setting present in a properties file passes the constructor's check and get() returns it.
    var config = new Configuration(List.of("config-test.required.in-file"), APP);
    assertEquals(config.get("config-test.required.in-file"), "ok");
  }

  @Test
  public void constructorWithRequiredSettingsErrorMessageListsMissing() {
    // Use case: When several required settings are missing from every source, the IllegalStateException message names
    // each missing key.
    try {
      new Configuration(List.of("config-test.required.absent.one", "config-test.required.absent.two"));
      fail("Expected IllegalStateException");
    } catch (IllegalStateException e) {
      assertTrue(e.getMessage().contains("config-test.required.absent.one"), "Message should list first missing key: " + e.getMessage());
      assertTrue(e.getMessage().contains("config-test.required.absent.two"), "Message should list second missing key: " + e.getMessage());
    }
  }

  @Test
  public void constructorWithRequiredSettingsOnly() {
    // Use case: A required setting set only as a system property passes the constructor's check and get() returns it.
    String key = "config-test.required.from-sysprop";
    System.setProperty(key, "ok");
    try {
      var config = new Configuration(List.of(key));
      assertEquals(config.get(key), "ok");
    } finally {
      System.clearProperty(key);
    }
  }

  @Test(expectedExceptions = IllegalStateException.class)
  public void constructorWithRequiredSettingsThrowsWhenMissing() {
    // Use case: Required settings that no source provides make the constructor throw IllegalStateException.
    new Configuration(List.of("config-test.required.absent.one", "config-test.required.absent.two"));
  }

  @Test
  public void constructorIgnoresNonExistentFile() {
    // Use case: A properties file that doesn't exist is skipped without error, and lookups return null.
    Path missing = PROJECT_DIR.resolve("does-not-exist.properties");
    assertFalse(Files.exists(missing), "Test assumes the file does not exist");
    var config = new Configuration(missing);
    assertNull(config.get("config-test.missing.from-absent-file"));
  }

  @Test
  public void constructorReadsExistingFileAroundNonExistentFile() {
    // Use case: A missing file listed before an existing one doesn't stop the existing file from loading.
    Path missing = PROJECT_DIR.resolve("does-not-exist.properties");
    assertFalse(Files.exists(missing), "Test assumes the file does not exist");
    var config = new Configuration(missing, APP);
    assertEquals(config.get("config-test.present.value"), "here");
  }

  @Test
  public void getBigDecimalParsesValue() {
    // Use case: getBigDecimal() parses a value with more precision than a double into an exact BigDecimal.
    String key = "config-test.big-decimal";
    System.setProperty(key, "3.14159265358979323846");
    try {
      var config = new Configuration();
      assertEquals(config.getBigDecimal(key), new BigDecimal("3.14159265358979323846"));
    } finally {
      System.clearProperty(key);
    }
  }

  @Test
  public void getBigDecimalReturnsDefaultWhenMissing() {
    // Use case: getBigDecimal() with a default returns that default when no source has the key.
    var config = new Configuration();
    assertEquals(config.getBigDecimal("config-test.missing.bd", new BigDecimal("42.5")), new BigDecimal("42.5"));
  }

  @Test
  public void getBigDecimalReturnsNullWhenMissing() {
    // Use case: getBigDecimal() without a default returns null when no source has the key.
    var config = new Configuration();
    assertNull(config.getBigDecimal("config-test.missing.bd"));
  }

  @Test
  public void getBigIntegerParsesValue() {
    // Use case: getBigInteger() parses a value too large for a long into an exact BigInteger.
    String key = "config-test.big-integer";
    System.setProperty(key, "12345678901234567890");
    try {
      var config = new Configuration();
      assertEquals(config.getBigInteger(key), new BigInteger("12345678901234567890"));
    } finally {
      System.clearProperty(key);
    }
  }

  @Test
  public void getBigIntegerReturnsDefaultWhenMissing() {
    // Use case: getBigInteger() with a default returns that default when no source has the key.
    var config = new Configuration();
    assertEquals(config.getBigInteger("config-test.missing.bi", BigInteger.valueOf(99)), BigInteger.valueOf(99));
  }

  @Test
  public void getBigIntegerReturnsNullWhenMissing() {
    // Use case: getBigInteger() without a default returns null when no source has the key.
    var config = new Configuration();
    assertNull(config.getBigInteger("config-test.missing.bi"));
  }

  @Test
  public void getBooleanInvalidValueParsesAsFalse() {
    // Use case: A value that isn't a case-insensitive match for true parses as false from both overloads, and the
    // default is not used because the setting is defined.
    String key = "config-test.bool-invalid";
    System.setProperty(key, "yes");
    try {
      var config = new Configuration();
      assertEquals(config.getBoolean(key), Boolean.FALSE);
      assertFalse(config.getBoolean(key, true));
    } finally {
      System.clearProperty(key);
    }
  }

  @Test
  public void getBooleanParsesFalse() {
    // Use case: A false value parses as false from both overloads, and the default is not used.
    String key = "config-test.bool-false";
    System.setProperty(key, "false");
    try {
      var config = new Configuration();
      assertEquals(config.getBoolean(key), Boolean.FALSE);
      assertFalse(config.getBoolean(key, true));
    } finally {
      System.clearProperty(key);
    }
  }

  @Test
  public void getBooleanParsesTrue() {
    // Use case: getBoolean() parses a true value into Boolean.TRUE.
    String key = "config-test.bool-true";
    System.setProperty(key, "true");
    try {
      var config = new Configuration();
      assertEquals(config.getBoolean(key), Boolean.TRUE);
    } finally {
      System.clearProperty(key);
    }
  }

  @Test
  public void getBooleanReturnsDefaultWhenMissing() {
    // Use case: getBoolean() with a default returns that default, true or false, when no source has the key.
    var config = new Configuration();
    assertTrue(config.getBoolean("config-test.missing.bool", true));
    assertFalse(config.getBoolean("config-test.missing.bool", false));
  }

  @Test
  public void getBooleanReturnsNullWhenMissing() {
    // Use case: getBoolean() without a default returns null when no source has the key.
    var config = new Configuration();
    assertNull(config.getBoolean("config-test.missing.bool"));
  }

  @Test
  public void getEnvVarOverridesSystemProperty() {
    // Use case: When a key exists as both an environment variable and a system property, get() returns the environment
    // variable's value.
    String envValue = System.getenv("PATH");
    assertNotNull(envValue, "Test assumes PATH env var is set");
    System.setProperty("PATH", "from-sysprop");
    try {
      var config = new Configuration();
      assertEquals(config.get("PATH"), envValue);
    } finally {
      System.clearProperty("PATH");
    }
  }

  @Test
  public void getIntegerParsesValue() {
    // Use case: getInteger() parses a numeric system property into an Integer.
    String key = "config-test.int";
    System.setProperty(key, "42");
    try {
      var config = new Configuration();
      assertEquals(config.getInteger(key), Integer.valueOf(42));
    } finally {
      System.clearProperty(key);
    }
  }

  @Test
  public void getIntegerReturnsDefaultWhenMissing() {
    // Use case: getInteger() with a default returns that default when no source has the key.
    var config = new Configuration();
    assertEquals(config.getInteger("config-test.missing.int", 99), 99);
  }

  @Test
  public void getIntegerReturnsNullWhenMissing() {
    // Use case: getInteger() without a default returns null when no source has the key.
    var config = new Configuration();
    assertNull(config.getInteger("config-test.missing.int"));
  }

  @Test
  public void getReadsFromEnvVarLiteralName() {
    // Use case: A key that exactly matches an environment variable name resolves to that variable's value.
    String envValue = System.getenv("PATH");
    assertNotNull(envValue, "Test assumes PATH env var is set");
    var config = new Configuration();
    assertEquals(config.get("PATH"), envValue);
  }

  @Test
  public void getReadsFromEnvVarNormalizedName() {
    // Use case: A key with no environment variable of its own falls back to its normalized upper-case name and returns
    // that variable's value.
    String envValue = System.getenv("PATH");
    assertNotNull(envValue, "Test assumes PATH env var is set");
    assertNull(System.getenv("path"), "Test assumes [path] is not a separate env var (case-sensitive systems)");
    var config = new Configuration();
    assertEquals(config.get("path"), envValue);
  }

  @Test
  public void getReadsFromMultipleFilesEarlierWins() {
    // Use case: A key defined in two properties files resolves to the value from the file listed first.
    var config = new Configuration(FIRST, SECOND);
    assertEquals(config.get("config-test.multi.shared"), "from-first");
  }

  @Test
  public void getReadsFromMultipleFilesFallsThroughToLater() {
    // Use case: A key missing from the first properties file is found in a later one.
    var config = new Configuration(FIRST, SECOND);
    assertEquals(config.get("config-test.multi.only-first"), "from-first");
    assertEquals(config.get("config-test.multi.only-second"), "from-second");
  }

  @Test
  public void getReadsFromPropertiesFile() {
    // Use case: A key defined in the properties file passed to the constructor is returned by get().
    var config = new Configuration(APP);
    assertEquals(config.get("my-app.some-setting"), "from-file");
  }

  @Test
  public void getReadsFromSystemProperty() {
    // Use case: With no files loaded, a key set as a system property is returned by get().
    String key = "config-test.sysprop-only";
    System.setProperty(key, "from-sysprop");
    try {
      var config = new Configuration();
      assertEquals(config.get(key), "from-sysprop");
    } finally {
      System.clearProperty(key);
    }
  }

  @Test
  public void getReturnsDefaultWhenMissing() {
    // Use case: get() with a default returns that default when no source has the key.
    var config = new Configuration();
    assertEquals(config.get("config-test.missing", "fallback"), "fallback");
  }

  @Test
  public void getReturnsNullWhenNotFound() {
    // Use case: get() without a default returns null when no source has the key.
    var config = new Configuration();
    assertNull(config.get("does.not.exist.anywhere.config.test"));
  }

  @Test
  public void getSystemPropertyOverridesFile() {
    // Use case: When a key is set as a system property and defined in a properties file, get() returns the system
    // property's value.
    String key = "config-test.precedence-sysprop-vs-file";
    System.setProperty(key, "from-sysprop");
    try {
      var config = new Configuration(APP);
      assertEquals(config.get(key), "from-sysprop");
    } finally {
      System.clearProperty(key);
    }
  }

  @DataProvider
  public static Object[][] unparseableValues() {
    return new Object[][]{
        {"getInteger", (BiFunction<Configuration, String, Object>) Configuration::getInteger, "abc", "For input string: \"abc\""},
        {"getInteger with a default", (BiFunction<Configuration, String, Object>) (c, k) -> c.getInteger(k, 1), "4.5", "For input string: \"4.5\""},
        {"getInteger past the int range", (BiFunction<Configuration, String, Object>) Configuration::getInteger, "2147483648", "For input string: \"2147483648\""},
        {"getInteger with surrounding whitespace", (BiFunction<Configuration, String, Object>) Configuration::getInteger, " 42 ", "For input string: \" 42 \""},
        {"getBigInteger", (BiFunction<Configuration, String, Object>) Configuration::getBigInteger, "12a", "For input string: \"12a\""},
        {"getBigInteger with a default", (BiFunction<Configuration, String, Object>) (c, k) -> c.getBigInteger(k, BigInteger.ONE), "", "Zero length BigInteger"},
        {"getBigDecimal", (BiFunction<Configuration, String, Object>) Configuration::getBigDecimal, "1.2.3", "Character array contains more than one decimal point."},
        {"getBigDecimal with a default", (BiFunction<Configuration, String, Object>) (c, k) -> c.getBigDecimal(k, BigDecimal.ONE), "abc", "Character a is neither a decimal digit number, decimal point, nor \"e\" notation exponential mark."}
    };
  }

  @Test
  public void getReadsFromEnvVarNormalizedNameWithPunctuation() {
    // Use case: A lower-case key with dots and dashes resolves to the environment variable named by upper-casing it and
    // replacing each of those characters with an underscore.
    // Pick the environment variable with the most underscores, so both separators are exercised when it has two.
    String envName = System.getenv()
                           .keySet()
                           .stream()
                           .filter(name -> name.matches("[A-Z0-9]+(_[A-Z0-9]+)+"))
                           .max(Comparator.comparingLong(name -> name.chars().filter(c -> c == '_').count()))
                           .orElseThrow(() -> new AssertionError("Test assumes an env var with an underscore in its name"));
    StringBuilder key = new StringBuilder();
    int separators = 0;
    for (char c : envName.toCharArray()) {
      key.append(c == '_' ? (separators++ % 2 == 0 ? '.' : '-') : Character.toLowerCase(c));
    }

    assertNull(System.getenv(key.toString()), "Test assumes [" + key + "] is not an env var");
    assertNull(System.getProperty(key.toString()), "Test assumes [" + key + "] is not a system property");
    var config = new Configuration();
    assertEquals(config.get(key.toString()), System.getenv(envName), "Key [" + key + "]");
  }

  @Test(dataProvider = "unparseableValues")
  public void typedGetterRejectsUnparseableValue(String getter, BiFunction<Configuration, String, Object> get,
                                                 String value, String message) {
    // Use case: A typed getter throws NumberFormatException for a defined value it can't parse, even when it has a
    // default, and doesn't trim whitespace from the value.
    String key = "config-test.unparseable";
    System.setProperty(key, value);
    try {
      var config = new Configuration();
      NumberFormatException e = expectThrows(NumberFormatException.class, () -> get.apply(config, key));
      assertEquals(e.getMessage(), message, getter);
    } finally {
      System.clearProperty(key);
    }
  }
}
