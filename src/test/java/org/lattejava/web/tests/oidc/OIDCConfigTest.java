/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.oidc;

import module java.base;
import module org.lattejava.web;
import module org.testng;

import static org.lattejava.web.tests.oidc.FusionAuthFixture.*;
import static org.testng.Assert.*;

public class OIDCConfigTest {
  @DataProvider
  public static Object[][] acceptedEndpoints() {
    return new Object[][]{
        {"https://idp.example.com/token"},
        {"http://localhost:9012/token"},
        {"http://LOCALHOST:9012/token"},
        {"http://127.0.0.1:9012/token"}
    };
  }

  @DataProvider
  public static Object[][] invalidConfigs() {
    String clientId = "clientId must not be null or blank";
    String clientSecret = "clientSecret must not be null or blank for confidential clients — set publicClient(true) " +
        "for public clients (CLI, native, desktop, SPA)";
    String endpoints = "Either [issuer] must be set or all four endpoints (authorize, token, userinfo, jwks) must be " +
        "set";
    String insecure = "] must use https (http:// is permitted only for localhost/127.0.0.1/::1): [";
    String scopes = "scopes must contain [openid]";
    return new Object[][]{
        // Client credentials.
        invalid(IllegalArgumentException.class, clientId, OIDCConfig::builder),
        invalid(IllegalArgumentException.class, clientId,
            () -> OIDCConfig.builder().issuer("https://x").clientSecret("s")),
        invalid(IllegalArgumentException.class, clientId,
            () -> OIDCConfig.builder().issuer("https://x").clientId(" ").clientSecret("s")),
        invalid(IllegalArgumentException.class, clientSecret,
            () -> OIDCConfig.builder().issuer("https://x").clientId("c")),
        invalid(IllegalArgumentException.class, clientSecret,
            () -> OIDCConfig.builder().issuer("https://x").clientId("c").clientSecret(" ")),
        invalid(IllegalArgumentException.class,
            "publicClient=true requires validateAccessToken=true — RFC 7662 introspection requires client " +
                "authentication and is incompatible with public clients",
            () -> endpoints().introspectionEndpoint(URI.create("https://idp/introspect"))
                             .clientSecret(null)
                             .publicClient(true)
                             .validateAccessToken(false)),

        // Issuer or explicit endpoints.
        invalid(IllegalArgumentException.class, endpoints, () -> OIDCConfig.builder().clientId("c").clientSecret("s")),
        invalid(IllegalArgumentException.class, endpoints,
            () -> OIDCConfig.builder()
                            .authorizeEndpoint(URI.create("https://idp/authorize"))
                            .tokenEndpoint(URI.create("https://idp/token"))
                            .clientId("c").clientSecret("s")),

        // Scopes and role extractor.
        invalid(IllegalArgumentException.class, scopes, () -> endpoints().scopes(List.of("profile", "email"))),
        invalid(IllegalArgumentException.class, scopes, () -> endpoints().scopes(null)),
        invalid(IllegalArgumentException.class, "roleExtractor must not be null",
            () -> endpoints().roleExtractor(null)),
        invalid(NullPointerException.class, "validator must not be null", () -> endpoints().accessTokenValidator(null)),

        // Insecure URIs, one per field (the token endpoint has its own tests).
        invalid(IllegalArgumentException.class, "[authorizeEndpoint" + insecure + "http://idp.example.com/authorize]",
            () -> endpoints().authorizeEndpoint(URI.create("http://idp.example.com/authorize"))),
        invalid(IllegalArgumentException.class,
            "[introspectionEndpoint" + insecure + "http://idp.example.com/introspect]",
            () -> endpoints().introspectionEndpoint(URI.create("http://idp.example.com/introspect"))),
        invalid(IllegalArgumentException.class, "[issuer" + insecure + "http://idp.example.com]",
            () -> OIDCConfig.builder().issuer("http://idp.example.com").clientId("c").clientSecret("s")),
        invalid(IllegalArgumentException.class, "[jwksEndpoint" + insecure + "http://idp.example.com/jwks]",
            () -> endpoints().jwksEndpoint(URI.create("http://idp.example.com/jwks"))),
        invalid(IllegalArgumentException.class, "[logoutEndpoint" + insecure + "http://idp.example.com/logout]",
            () -> OIDCConfig.builder()
                            .issuer("https://idp").clientId("c").clientSecret("s")
                            .logoutEndpoint(URI.create("http://idp.example.com/logout"))),
        invalid(IllegalArgumentException.class, "[userinfoEndpoint" + insecure + "http://idp.example.com/userinfo]",
            () -> endpoints().userinfoEndpoint(URI.create("http://idp.example.com/userinfo"))),

        // Discovery and introspection.
        invalid(IllegalStateException.class,
            "Failed to fetch OIDC discovery document for issuer [http://localhost:1/x]",
            () -> OIDCConfig.builder().issuer("http://localhost:1/x").clientId("c").clientSecret("s")),
        invalid(IllegalStateException.class,
            "validateAccessToken=false requires introspectionEndpoint — set explicitly or provide issuer for discovery",
            () -> endpoints().validateAccessToken(false))
    };
  }

  @DataProvider
  public static Object[][] rejectedEndpoints() {
    return new Object[][]{
        {"http://idp.example.com/token"},
        {"http://127.0.0.2:9012/token"},
        {"http://localhost.example.com/token"},
        {"ftp://localhost/token"}
    };
  }

  private static OIDCConfig buildWithTokenEndpoint(String tokenEndpoint) {
    return endpoints().tokenEndpoint(URI.create(tokenEndpoint))
                      .build();
  }

  /**
   * A confidential-client builder with all four required endpoints set explicitly, so it builds without discovery.
   */
  private static OIDCConfig.Builder endpoints() {
    return OIDCConfig.builder()
                     .authorizeEndpoint(URI.create("https://idp/authorize"))
                     .tokenEndpoint(URI.create("https://idp/token"))
                     .userinfoEndpoint(URI.create("https://idp/userinfo"))
                     .jwksEndpoint(URI.create("https://idp/jwks"))
                     .clientId("c").clientSecret("s");
  }

  private static Object[] invalid(Class<? extends RuntimeException> type, String message,
                                  Supplier<OIDCConfig.Builder> builder) {
    return new Object[]{type, message, builder};
  }

  @Test(dataProvider = "acceptedEndpoints")
  public void builder_secureOrLoopbackEndpoint_accepted(String tokenEndpoint) {
    // Use case: An endpoint is accepted over https on any host, and over plain http only on a loopback host.
    assertEquals(buildWithTokenEndpoint(tokenEndpoint).tokenEndpoint(), URI.create(tokenEndpoint));
  }

  @Test(dataProvider = "rejectedEndpoints")
  public void builder_insecureEndpoint_rejected(String tokenEndpoint) {
    // Use case: An endpoint that is neither https nor plain http on a loopback host is rejected, naming the field and
    // the URI.
    var e = expectThrows(IllegalArgumentException.class, () -> buildWithTokenEndpoint(tokenEndpoint));
    assertEquals(e.getMessage(), "[tokenEndpoint] must use https (http:// is permitted only for localhost/127.0.0.1/::1): [" + tokenEndpoint + "]");
  }

  @Test(dataProvider = "invalidConfigs")
  public void builder_invalidConfig_throws(Class<? extends RuntimeException> type, String message,
                                           Supplier<OIDCConfig.Builder> builder) {
    // Use case: A builder with a missing, blank, insecure or unresolvable setting fails to build with an exception
    // that names the setting.
    var e = expectThrows(type, () -> builder.get().build());
    assertEquals(e.getMessage(), message);
  }

  @Test
  public void builder_allExplicitEndpoints_validatesWithoutIssuer() {
    // Use case: A config with every endpoint set explicitly builds without an issuer.
    var config = OIDCConfig.builder()
                           .authorizeEndpoint(URI.create("https://idp/authorize"))
                           .tokenEndpoint(URI.create("https://idp/token"))
                           .userinfoEndpoint(URI.create("https://idp/userinfo"))
                           .jwksEndpoint(URI.create("https://idp/jwks"))
                           .clientId("c").clientSecret("s")
                           .build();
    assertNull(config.issuer());
    assertNotNull(config.authorizeEndpoint());
  }

  @Test
  public void builder_defaults_setSensibleValues() {
    // Use case: A config with only an issuer and client credentials discovers its endpoints and gets the default
    // scopes, access token validation and role extractor.
    var config = OIDCConfig.builder()
                           .issuer("http://localhost:9012/10000000-0000-0000-0000-000000000001")
                           .clientId("my-client")
                           .clientSecret("secret")
                           .build();

    assertEquals(config.authorizeEndpoint(), URI.create(FA_BASE_URL + "/oauth2/authorize/" + STANDARD_TENANT_ID));
    assertEquals(config.jwksEndpoint(), URI.create(FA_BASE_URL + "/.well-known/jwks.json"));
    assertEquals(config.logoutEndpoint(), URI.create(FA_BASE_URL + "/oauth2/logout/" + STANDARD_TENANT_ID));
    assertEquals(config.tokenEndpoint(), URI.create(FA_BASE_URL + "/oauth2/token/" + STANDARD_TENANT_ID));

    assertEquals(config.scopes(), List.of("openid", "profile", "email", "offline_access"));
    assertTrue(config.validateAccessToken());
    assertNotNull(config.roleExtractor());
    assertNull(config.accessTokenValidator());
  }

  @Test
  public void builder_localhostHTTPIssuer_permitted() {
    // Use case: An http issuer on localhost is accepted and kept as given.
    var config = OIDCConfig.builder()
                           .issuer("http://localhost:9012/10000000-0000-0000-0000-000000000001")
                           .clientId("c").clientSecret("s")
                           .build();
    assertEquals(config.issuer(), "http://localhost:9012/10000000-0000-0000-0000-000000000001");
  }

  @Test
  public void builder_publicClient_omitsSecret() {
    // Use case: A public client builds without a client secret.
    var config = OIDCConfig.builder()
                           .authorizeEndpoint(URI.create("https://idp/authorize"))
                           .tokenEndpoint(URI.create("https://idp/token"))
                           .userinfoEndpoint(URI.create("https://idp/userinfo"))
                           .jwksEndpoint(URI.create("https://idp/jwks"))
                           .clientId("public-cli")
                           .publicClient(true)
                           .build();
    assertTrue(config.publicClient());
    assertNull(config.clientSecret());
  }

  @Test
  public void builder_defaults_confidentialClient() {
    // Use case: A config that doesn't opt into a public client is a confidential client.
    var config = OIDCConfig.builder()
                           .issuer("http://localhost:9012/10000000-0000-0000-0000-000000000001")
                           .clientId("c").clientSecret("s")
                           .build();
    assertFalse(config.publicClient());
  }
}
