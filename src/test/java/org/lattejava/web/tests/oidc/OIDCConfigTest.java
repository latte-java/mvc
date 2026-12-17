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
        {"http://127.0.0.1:9012/token"},
        {"http://[::1]:9012/token"}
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
    return OIDCConfig.builder()
                     .authorizeEndpoint(URI.create("https://idp/authorize"))
                     .tokenEndpoint(URI.create(tokenEndpoint))
                     .userinfoEndpoint(URI.create("https://idp/userinfo"))
                     .jwksEndpoint(URI.create("https://idp/jwks"))
                     .clientId("c").clientSecret("s")
                     .build();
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

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void builder_missingClientId_throws() {
    // Use case: Building without a client id throws IllegalArgumentException.
    OIDCConfig.builder().issuer("https://x").clientSecret("s").build();
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void builder_missingClientSecret_throws() {
    // Use case: Building a confidential client without a client secret throws IllegalArgumentException.
    OIDCConfig.builder().issuer("https://x").clientId("c").build();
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

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void builder_publicClient_withIntrospection_throws() {
    // Use case: A public client configured for introspection throws IllegalArgumentException because introspection
    // needs client authentication.
    OIDCConfig.builder()
              .authorizeEndpoint(URI.create("https://idp/authorize"))
              .tokenEndpoint(URI.create("https://idp/token"))
              .userinfoEndpoint(URI.create("https://idp/userinfo"))
              .jwksEndpoint(URI.create("https://idp/jwks"))
              .introspectionEndpoint(URI.create("https://idp/introspect"))
              .clientId("public-cli")
              .publicClient(true)
              .validateAccessToken(false)
              .build();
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

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void builder_neitherIssuerNorAllEndpoints_throws() {
    // Use case: Building with neither an issuer nor explicit endpoints throws IllegalArgumentException.
    OIDCConfig.builder().clientId("c").clientSecret("s").build();
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void builder_nonHTTPSIssuer_throws() {
    // Use case: An http issuer on a non-localhost host throws IllegalArgumentException.
    OIDCConfig.builder().issuer("http://idp.example.com").clientId("c").clientSecret("s").build();
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void builder_nonHTTPSLogoutEndpoint_throws() {
    // Use case: An http logout endpoint on a non-localhost host throws IllegalArgumentException even when the issuer is
    // HTTPS.
    OIDCConfig.builder()
              .issuer("https://idp").clientId("c").clientSecret("s")
              .logoutEndpoint(URI.create("http://idp.example.com/logout"))
              .build();
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void builder_partialEndpointsNoIssuer_throws() {
    // Use case: Setting only some endpoints with no issuer to discover the rest throws IllegalArgumentException.
    OIDCConfig.builder()
              .authorizeEndpoint(URI.create("https://idp/authorize"))
              .tokenEndpoint(URI.create("https://idp/token"))
              .clientId("c").clientSecret("s")
              .build();
  }

  @Test(expectedExceptions = IllegalArgumentException.class)
  public void builder_scopesMissingOpenid_throws() {
    // Use case: A scopes list without the openid scope throws IllegalArgumentException.
    OIDCConfig.builder()
              .issuer("https://idp").clientId("c").clientSecret("s")
              .scopes(List.of("profile", "email"))
              .build();
  }

  @Test
  public void requiredFields() {
    // Use case: Building with no fields, or with client credentials but no issuer or endpoints, throws
    // IllegalArgumentException.
    assertThrows(IllegalArgumentException.class, () -> OIDCConfig.builder().build());
    assertThrows(IllegalArgumentException.class,
        () -> OIDCConfig.builder().clientId("c").clientSecret("s").build()); // no issuer/endpoints
  }

  @Test
  public void validateAccessTokenFalseRequiresIntrospection() {
    // Use case: Turning off access token validation without an introspection endpoint throws IllegalStateException.
    assertThrows(IllegalStateException.class, () -> OIDCConfig.builder()
                                                              .authorizeEndpoint(URI.create("https://idp/auth"))
                                                              .tokenEndpoint(URI.create("https://idp/token"))
                                                              .userinfoEndpoint(URI.create("https://idp/userinfo"))
                                                              .jwksEndpoint(URI.create("https://idp/jwks"))
                                                              .clientId("c").clientSecret("s")
                                                              .validateAccessToken(false)
                                                              .build());
  }
}
