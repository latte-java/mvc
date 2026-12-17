/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.middleware;

import module java.base;
import module org.lattejava.web;
import module org.testng;

import static org.testng.Assert.*;

/**
 * Tests the typed {@code add*} and {@code remove*} methods of {@link CSP}, one row per directive.
 */
public class CSPTypedSourceTest {
  @DataProvider
  public static Object[][] typedSourceMethods() {
    return new Object[][]{
        {"base-uri", (Sources) CSP::addBaseUri, (Sources) CSP::removeBaseUri},
        {"child-src", (Sources) CSP::addChildSrc, (Sources) CSP::removeChildSrc},
        {"connect-src", (Sources) CSP::addConnectSrc, (Sources) CSP::removeConnectSrc},
        {"default-src", (Sources) CSP::addDefaultSrc, (Sources) CSP::removeDefaultSrc},
        {"font-src", (Sources) CSP::addFontSrc, (Sources) CSP::removeFontSrc},
        {"form-action", (Sources) CSP::addFormAction, (Sources) CSP::removeFormAction},
        {"frame-ancestors", (Sources) CSP::addFrameAncestors, (Sources) CSP::removeFrameAncestors},
        {"frame-src", (Sources) CSP::addFrameSrc, (Sources) CSP::removeFrameSrc},
        {"img-src", (Sources) CSP::addImgSrc, (Sources) CSP::removeImgSrc},
        {"manifest-src", (Sources) CSP::addManifestSrc, (Sources) CSP::removeManifestSrc},
        {"media-src", (Sources) CSP::addMediaSrc, (Sources) CSP::removeMediaSrc},
        {"object-src", (Sources) CSP::addObjectSrc, (Sources) CSP::removeObjectSrc},
        {"sandbox", (Sources) CSP::addSandbox, (Sources) CSP::removeSandbox},
        {"script-src", (Sources) CSP::addScriptSrc, (Sources) CSP::removeScriptSrc},
        {"style-src", (Sources) CSP::addStyleSrc, (Sources) CSP::removeStyleSrc},
        {"worker-src", (Sources) CSP::addWorkerSrc, (Sources) CSP::removeWorkerSrc}
    };
  }

  @Test(dataProvider = "typedSourceMethods")
  public void typedAddAndRemove(String directive, Sources add, Sources remove) {
    // Use case: Each typed add method creates or appends to its own directive without repeating a value, and each typed
    // remove method removes values from that directive and drops it once it is empty.
    CSP csp = CSP.empty().upgradeInsecureRequests();

    // Adding creates the directive, and adding again appends only the new value.
    add.apply(csp, "https://a.example.com");
    add.apply(csp, "https://a.example.com", "https://b.example.com");
    assertEquals(csp.build(), "upgrade-insecure-requests; " + directive + " https://a.example.com https://b.example.com");

    // Removing leaves the other value, and removing that drops the directive.
    remove.apply(csp, "https://a.example.com");
    assertEquals(csp.build(), "upgrade-insecure-requests; " + directive + " https://b.example.com");
    remove.apply(csp, "https://b.example.com");
    assertEquals(csp.build(), "upgrade-insecure-requests");
  }

  @FunctionalInterface
  public interface Sources {
    CSP apply(CSP csp, String... sources);
  }
}
