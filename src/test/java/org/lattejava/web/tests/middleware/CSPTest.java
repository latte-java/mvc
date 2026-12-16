/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.middleware;

import module org.lattejava.web;
import module org.testng;

import static org.testng.Assert.*;

public class CSPTest {
  public static final String DEFAULT = "default-src 'self'; style-src 'self' https://fonts.googleapis.com; " +
      "font-src 'self' https://fonts.gstatic.com; img-src 'self'; object-src 'none'; base-uri 'self'; " +
      "frame-ancestors 'none'; form-action 'self'; upgrade-insecure-requests";

  @Test
  public void addDirective_appendsToExisting() {
    // Use case: addDirective appends a source to an existing directive and keeps the sources already there.
    String out = CSP.empty()
                    .directive("style-src", "'self'")
                    .addDirective("style-src", "https://cdn.example.com")
                    .build();
    assertEquals(out, "style-src 'self' https://cdn.example.com");
  }

  @Test
  public void addDirective_createsDirectiveIfAbsent() {
    // Use case: addDirective creates the directive when the policy doesn't have it yet.
    assertEquals(CSP.empty().addDirective("script-src", "'self'").build(), "script-src 'self'");
  }

  @Test
  public void addDirective_isIdempotent() {
    // Use case: Adding a source that's already present, or the same source twice in one call, leaves one copy of it.
    String out = CSP.empty()
                    .directive("style-src", "'self'")
                    .addDirective("style-src", "'self'")
                    .addDirective("style-src", "https://x", "https://x")
                    .build();
    assertEquals(out, "style-src 'self' https://x");
  }

  @Test
  public void addDirective_promotesFlagToSourceList() {
    // Use case: addDirective on a directive declared with no values turns it into a source list.
    String out = CSP.empty()
                    .directive("script-src")
                    .addDirective("script-src", "'self'")
                    .build();
    assertEquals(out, "script-src 'self'");
  }

  @Test
  public void constants_areQuoted() {
    // Use case: The CSP keyword constants include their single quotes, so they can be passed as sources directly.
    assertEquals(CSP.NONE, "'none'");
    assertEquals(CSP.SELF, "'self'");
    assertEquals(CSP.STRICT_DYNAMIC, "'strict-dynamic'");
    assertEquals(CSP.UNSAFE_EVAL, "'unsafe-eval'");
    assertEquals(CSP.UNSAFE_HASHES, "'unsafe-hashes'");
    assertEquals(CSP.UNSAFE_INLINE, "'unsafe-inline'");
    assertEquals(CSP.WASM_UNSAFE_EVAL, "'wasm-unsafe-eval'");
    assertEquals(CSP.REPORT_SAMPLE, "'report-sample'");
    assertEquals(CSP.INLINE_SPECULATION_RULES, "'inline-speculation-rules'");
  }

  @Test
  public void defaults_matchesCurrentSecurityHeadersDefaultString() {
    // Use case: CSP.defaults() builds the same policy that SecurityHeaders sends by default.
    assertEquals(CSP.defaults().build(), DEFAULT);
  }

  @Test
  public void defaults_returnsFreshInstance() {
    // Use case: Each CSP.defaults() call returns its own instance, so changing one leaves the others at the default
    // policy.
    CSP a = CSP.defaults();
    CSP b = CSP.defaults();
    a.addStyleSrc("https://x");
    assertEquals(b.build(), DEFAULT);
  }

  @Test
  public void directive_multipleDirectivesJoinedWithSemicolonSpace() {
    // Use case: Multiple directives are joined by a semicolon and a space, with each directive's sources separated by
    // single spaces.
    String out = CSP.empty()
                    .directive("default-src", "'self'")
                    .directive("img-src", "'self'", "data:")
                    .build();
    assertEquals(out, "default-src 'self'; img-src 'self' data:");
  }

  @Test
  public void directive_noValuesRendersFlagDirective() {
    // Use case: A directive set with no values builds as a bare flag directive.
    assertEquals(CSP.empty().directive("upgrade-insecure-requests").build(),
        "upgrade-insecure-requests");
  }

  @Test
  public void directive_replaceKeepsInsertionSlot() {
    // Use case: Setting a directive again replaces its sources and keeps its original position in the policy.
    String out = CSP.empty()
                    .directive("default-src", "'self'")
                    .directive("img-src", "'self'")
                    .directive("default-src", "'none'")
                    .build();
    assertEquals(out, "default-src 'none'; img-src 'self'");
  }

  @Test
  public void directive_setsSingleSourceListDirective() {
    // Use case: A directive with sources builds as its name followed by the space-separated sources.
    assertEquals(CSP.empty().directive("script-src", "'self'", "https://x").build(),
        "script-src 'self' https://x");
  }

  @Test
  public void empty_buildsEmptyString() {
    // Use case: A policy with no directives builds to an empty string.
    assertEquals(CSP.empty().build(), "");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void nonce_rejectsEmpty() {
    // Use case: An empty nonce throws IllegalArgumentException.
    CSP.nonce("");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void nonce_rejectsNull() {
    // Use case: A null nonce throws IllegalArgumentException.
    CSP.nonce(null);
  }

  @Test
  public void nonce_wrapsInQuotesAndPrefix() {
    // Use case: CSP.nonce() returns the value as a quoted nonce source expression.
    assertEquals(CSP.nonce("abc123"), "'nonce-abc123'");
  }

  @Test
  public void removeDirective_emptyingDropsDirective() {
    // Use case: Removing the last source from a directive drops the directive from the policy.
    String out = CSP.empty()
                    .directive("default-src", "'self'")
                    .directive("script-src", "'self'")
                    .removeDirective("script-src", "'self'")
                    .build();
    assertEquals(out, "default-src 'self'");
  }

  @Test
  public void removeDirective_immuneToFlagDirectives() {
    // Use case: removeDirective on a flag directive leaves the flag in the policy.
    String out = CSP.empty()
                    .directive("upgrade-insecure-requests")
                    .removeDirective("upgrade-insecure-requests", "anything")
                    .build();
    assertEquals(out, "upgrade-insecure-requests");
  }

  @Test
  public void removeDirective_noOpIfDirectiveAbsent() {
    // Use case: removeDirective on a directive that was never set leaves the policy unchanged.
    String out = CSP.empty()
                    .directive("default-src", "'self'")
                    .removeDirective("script-src", "'self'")
                    .build();
    assertEquals(out, "default-src 'self'");
  }

  @Test
  public void removeDirective_removesOnlyNamedValues() {
    // Use case: removeDirective removes only the named source and keeps the rest in order.
    String out = CSP.empty()
                    .directive("style-src", "'self'", "https://a", "https://b")
                    .removeDirective("style-src", "https://a")
                    .build();
    assertEquals(out, "style-src 'self' https://b");
  }

  @Test
  public void remove_dropsEntireDirective() {
    // Use case: remove() drops a whole directive by name and leaves the other directives.
    String out = CSP.empty()
                    .directive("default-src", "'self'")
                    .directive("upgrade-insecure-requests")
                    .remove("upgrade-insecure-requests")
                    .build();
    assertEquals(out, "default-src 'self'");
  }

  @Test
  public void remove_noOpIfAbsent() {
    // Use case: remove() on a directive the policy doesn't have leaves the policy unchanged.
    String out = CSP.empty()
                    .directive("default-src", "'self'")
                    .remove("script-src")
                    .build();
    assertEquals(out, "default-src 'self'");
  }

  @Test
  public void reportTo_singleGroupName() {
    // Use case: reportTo with one group name builds a report-to directive naming that group.
    assertEquals(CSP.empty().reportTo("csp-endpoint").build(), "report-to csp-endpoint");
  }

  @Test
  public void reportUri_replaceWithMultipleURIs() {
    // Use case: reportUri with several URIs builds one report-uri directive listing them in the order given.
    assertEquals(
        CSP.empty().reportUri("https://a.example/r", "https://b.example/r").build(),
        "report-uri https://a.example/r https://b.example/r");
  }

  @Test
  public void requireTrustedTypesFor_emitsTokens() {
    // Use case: requireTrustedTypesFor builds a require-trusted-types-for directive with the given token.
    assertEquals(
        CSP.empty().requireTrustedTypesFor("'script'").build(),
        "require-trusted-types-for 'script'");
  }

  @Test
  public void sandbox_noArgEnablesEmptyTokenList() {
    // Use case: sandbox() with no tokens builds a bare sandbox directive.
    assertEquals(CSP.empty().sandbox().build(), "sandbox");
  }

  @Test
  public void sandbox_replaceAddRemove() {
    // Use case: sandbox(), addSandbox and removeSandbox replace, append and remove tokens, and the remaining tokens
    // build in insertion order.
    String out = CSP.empty()
                    .sandbox("allow-forms", "allow-scripts")
                    .addSandbox("allow-same-origin")
                    .removeSandbox("allow-forms")
                    .build();
    assertEquals(out, "sandbox allow-scripts allow-same-origin");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void sha256_rejectsEmpty() {
    // Use case: An empty sha256 hash throws IllegalArgumentException.
    CSP.sha256("");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void sha256_rejectsNull() {
    // Use case: A null sha256 hash throws IllegalArgumentException.
    CSP.sha256(null);
  }

  @Test
  public void sha256_wrapsInQuotesAndPrefix() {
    // Use case: CSP.sha256() returns the hash as a quoted sha256 source expression.
    assertEquals(CSP.sha256("aZkLp="), "'sha256-aZkLp='");
  }

  @Test
  public void sha384_wrapsInQuotesAndPrefix() {
    // Use case: CSP.sha384() returns the hash as a quoted sha384 source expression.
    assertEquals(CSP.sha384("abc="), "'sha384-abc='");
  }

  @Test
  public void sha512_wrapsInQuotesAndPrefix() {
    // Use case: CSP.sha512() returns the hash as a quoted sha512 source expression.
    assertEquals(CSP.sha512("xyz="), "'sha512-xyz='");
  }

  @Test
  public void trustedTypes_emitsPolicyNames() {
    // Use case: trustedTypes builds a trusted-types directive listing the given policy names.
    assertEquals(
        CSP.empty().trustedTypes("default", "myPolicy").build(),
        "trusted-types default myPolicy");
  }

  @Test
  public void typedAdd_appendsToDirective() {
    // Use case: The typed add methods append to an existing directive or create it when it's absent.
    assertEquals(
        CSP.empty().styleSrc(CSP.SELF).addStyleSrc("https://cdn.example.com").build(),
        "style-src 'self' https://cdn.example.com");
    assertEquals(
        CSP.empty().addScriptSrc(CSP.SELF, CSP.nonce("abc")).build(),
        "script-src 'self' 'nonce-abc'");
  }

  @Test
  public void typedRemove_removesFromDirective() {
    // Use case: The typed remove methods remove only the named source from their directive.
    assertEquals(
        CSP.empty()
           .styleSrc(CSP.SELF, "https://a", "https://b")
           .removeStyleSrc("https://a")
           .build(),
        "style-src 'self' https://b");
  }

  @Test
  public void typedReplace_mapsToDirectiveName() {
    // Use case: Each typed setter writes its matching hyphenated directive with the given sources.
    assertEquals(CSP.empty().baseUri(CSP.SELF).build(), "base-uri 'self'");
    assertEquals(CSP.empty().childSrc(CSP.SELF).build(), "child-src 'self'");
    assertEquals(CSP.empty().connectSrc(CSP.SELF).build(), "connect-src 'self'");
    assertEquals(CSP.empty().defaultSrc(CSP.SELF).build(), "default-src 'self'");
    assertEquals(CSP.empty().fontSrc(CSP.SELF).build(), "font-src 'self'");
    assertEquals(CSP.empty().formAction(CSP.SELF).build(), "form-action 'self'");
    assertEquals(CSP.empty().frameAncestors(CSP.NONE).build(), "frame-ancestors 'none'");
    assertEquals(CSP.empty().frameSrc(CSP.SELF).build(), "frame-src 'self'");
    assertEquals(CSP.empty().imgSrc(CSP.SELF).build(), "img-src 'self'");
    assertEquals(CSP.empty().manifestSrc(CSP.SELF).build(), "manifest-src 'self'");
    assertEquals(CSP.empty().mediaSrc(CSP.SELF).build(), "media-src 'self'");
    assertEquals(CSP.empty().objectSrc(CSP.NONE).build(), "object-src 'none'");
    assertEquals(CSP.empty().scriptSrc(CSP.SELF).build(), "script-src 'self'");
    assertEquals(CSP.empty().styleSrc(CSP.SELF).build(), "style-src 'self'");
    assertEquals(CSP.empty().workerSrc(CSP.SELF).build(), "worker-src 'self'");
  }

  @Test
  public void upgradeInsecureRequests_enables() {
    // Use case: upgradeInsecureRequests() with no argument adds the flag directive.
    assertEquals(CSP.empty().upgradeInsecureRequests().build(), "upgrade-insecure-requests");
  }

  @Test
  public void upgradeInsecureRequests_trueAddsFalseRemoves() {
    // Use case: upgradeInsecureRequests(true) adds the flag directive and upgradeInsecureRequests(false) removes it.
    CSP csp = CSP.empty().upgradeInsecureRequests(true);
    assertEquals(csp.build(), "upgrade-insecure-requests");
    csp.upgradeInsecureRequests(false);
    assertEquals(csp.build(), "");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void validation_addDirectiveValidates() {
    // Use case: addDirective validates values like directive() does, so a value containing a space throws
    // IllegalArgumentException.
    CSP.empty().addDirective("script-src", "a b");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void validation_rejectsEmptyDirectiveName() {
    // Use case: An empty directive name throws IllegalArgumentException.
    CSP.empty().directive("", "'self'");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void validation_rejectsEmptyValue() {
    // Use case: An empty source value throws IllegalArgumentException.
    CSP.empty().directive("script-src", "");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void validation_rejectsLeadingHyphenDirectiveName() {
    // Use case: A directive name that starts with a hyphen throws IllegalArgumentException.
    CSP.empty().directive("-foo", "'self'");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void validation_rejectsSemicolonInDirectiveName() {
    // Use case: A semicolon in a directive name would split the header, so it throws IllegalArgumentException.
    CSP.empty().directive("a;b", "'self'");
  }

  @Test(expectedExceptions = IllegalArgumentException.class,
      expectedExceptionsMessageRegExp = ".*\\[a;b\\].*")
  public void validation_rejectsSemicolonInValue() {
    // Use case: A semicolon in a source value would inject a directive, so it throws IllegalArgumentException naming
    // the value.
    CSP.empty().directive("script-src", "a;b");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void validation_rejectsTabInValue() {
    // Use case: A tab inside a source value throws IllegalArgumentException.
    CSP.empty().directive("script-src", "a\tb");
  }

  @Test(expectedExceptions = IllegalArgumentException.class,
      expectedExceptionsMessageRegExp = ".*\\[Script-Src\\].*")
  public void validation_rejectsUppercaseDirectiveName() {
    // Use case: An uppercase directive name throws IllegalArgumentException naming the value.
    CSP.empty().directive("Script-Src", "'self'");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void validation_rejectsWhitespaceInDirectiveName() {
    // Use case: A space in a directive name throws IllegalArgumentException.
    CSP.empty().directive("a b", "'self'");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void validation_rejectsWhitespaceInValue() {
    // Use case: A space inside a single source value throws IllegalArgumentException.
    CSP.empty().directive("script-src", "a b");
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void validation_removeDirectiveValidatesValues() {
    // Use case: removeDirective validates the values to remove, so a value containing a space throws
    // IllegalArgumentException.
    CSP.empty().directive("script-src", "'self'").removeDirective("script-src", "a b");
  }
}
