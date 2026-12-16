/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.oidc;

import module java.base;
import module org.lattejava.http;
import module org.lattejava.jwt;

import org.lattejava.web.oidc.internal.Tools;

/**
 * Configuration for an {@link OIDC} instance representing the IdP relationship. Use {@link #builder()} to construct.
 * <p>
 * Either {@code issuer} (for OIDC Discovery) or all four endpoint URLs (authorize, token, userinfo, jwks) must be
 * provided. Mixing is allowed; explicit endpoints override discovered ones. Discovery also fills in the logout and
 * introspection endpoints when the IdP advertises them. {@code validateAccessToken=false} requires an introspection
 * endpoint, and not every IdP advertises one (FusionAuth does not), so set {@code introspectionEndpoint} explicitly in
 * that case.
 * <p>
 * Public-client mode ({@code publicClient=true}) is for clients that have no securely held {@code client_secret} —
 * native, desktop, CLI, console, and single-page apps. In this mode {@code clientSecret} may be omitted; the token
 * endpoint is authenticated by including {@code client_id} in the request form body (RFC 6749 §3.2.1) and PKCE provides
 * the proof-of-possession. RFC 7662 introspection is not supported for public clients because nearly all IdPs require
 * client authentication on the introspect endpoint; configuring {@code publicClient=true} with
 * {@code validateAccessToken=false} is rejected at build time.
 * <p>
 * An IdP signs id tokens and access tokens with keys from the same JWKS, and both carry the client id as an audience,
 * so an id token passes as an access token unless something tells them apart. IdPs mark the token type in different
 * places, so the check is a predicate set with {@link Builder#accessTokenValidator(Predicate)}. FusionAuth, for
 * example, sets the {@code tty} claim to {@code at} on access tokens, and IdPs that follow RFC 9068 set the
 * {@code typ} header to {@code at+jwt}.
 *
 * @author Brian Pontarelli
 */
public record OIDCConfig(
    String issuer,
    URI authorizeEndpoint,
    URI tokenEndpoint,
    URI userinfoEndpoint,
    URI jwksEndpoint,
    URI logoutEndpoint,
    URI introspectionEndpoint,
    String clientId,
    String clientSecret,
    List<String> scopes,
    Function<JWT, Set<String>> roleExtractor,
    boolean validateAccessToken,
    boolean publicClient,
    Predicate<JWT> accessTokenValidator
) {

  /**
   * @return A new Builder pre-populated with sensible defaults for all optional fields.
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * A builder for {@link OIDCConfig}. All optional fields are pre-populated with sensible defaults; required fields
   * (issuer or all four endpoints, clientId, and clientSecret for confidential clients) must be set explicitly. Call
   * {@link #build()} to produce an immutable config — validation runs at build time and throws on violation.
   */
  public static class Builder {
    private Predicate<JWT> accessTokenValidator;
    private URI authorizeEndpoint;
    private String clientId;
    private String clientSecret;
    private URI introspectionEndpoint;
    private String issuer;
    private URI jwksEndpoint;
    private URI logoutEndpoint;
    private boolean publicClient = false;
    private Function<JWT, Set<String>> roleExtractor = jwt -> {
      var roles = jwt.getList("roles", String.class);
      return new HashSet<>(roles);
    };
    private List<String> scopes = List.of("openid", "profile", "email", "offline_access");
    private URI tokenEndpoint;
    private URI userinfoEndpoint;
    private boolean validateAccessToken = true;

    /**
     * Sets a check that every access token must pass after its signature and audience are verified. Use it to reject
     * a token of another type, such as an id token. Not set by default, because the way a token's type is marked
     * differs by IdP. A token is rejected when the predicate returns {@code false} or throws.
     * <p>
     * For FusionAuth: {@code jwt -> "at".equals(jwt.getString("tty"))}. For an IdP that follows RFC 9068:
     * {@code jwt -> "at+jwt".equals(jwt.header().typ())}.
     * <p>
     * With {@code validateAccessToken(false)} the JWT is built from the introspection response, so it has the
     * response's claims and no header.
     *
     * @param validator The check, which returns {@code true} for an access token.
     * @return This builder.
     */
    public Builder accessTokenValidator(Predicate<JWT> validator) {
      this.accessTokenValidator = Objects.requireNonNull(validator, "validator must not be null");
      return this;
    }

    public Builder authorizeEndpoint(URI value) {
      this.authorizeEndpoint = value;
      return this;
    }

    /**
     * Validates the builder state and returns a new immutable {@link OIDCConfig}.
     *
     * @return The immutable config.
     * @throws IllegalArgumentException if any required field is missing or any constraint is violated.
     * @throws IllegalStateException    if discovery fails, a required endpoint is still unresolved after discovery, or
     *                                  {@code validateAccessToken} is {@code false} without an introspection endpoint.
     */
    public OIDCConfig build() {
      if (clientId == null || clientId.isBlank()) {
        throw new IllegalArgumentException("clientId must not be null or blank");
      }

      if (!publicClient && (clientSecret == null || clientSecret.isBlank())) {
        throw new IllegalArgumentException(
            "clientSecret must not be null or blank for confidential clients — set publicClient(true) for public clients (CLI, native, desktop, SPA)");
      }

      if (publicClient && !validateAccessToken) {
        throw new IllegalArgumentException(
            "publicClient=true requires validateAccessToken=true — RFC 7662 introspection requires client authentication and is incompatible with public clients");
      }

      boolean hasIssuer = issuer != null && !issuer.isBlank();
      boolean hasAllEndpoints = authorizeEndpoint != null && tokenEndpoint != null
          && userinfoEndpoint != null && jwksEndpoint != null;
      if (!hasIssuer && !hasAllEndpoints) {
        throw new IllegalArgumentException(
            "Either [issuer] must be set or all four endpoints (authorize, token, userinfo, jwks) must be set");
      }

      if (scopes == null || !scopes.contains("openid")) {
        throw new IllegalArgumentException("scopes must contain [openid]");
      }

      if (roleExtractor == null) {
        throw new IllegalArgumentException("roleExtractor must not be null");
      }

      Tools.requireSecureURI("authorizeEndpoint", authorizeEndpoint);
      Tools.requireSecureURI("introspectionEndpoint", introspectionEndpoint);
      Tools.requireSecureURI("issuer", issuer == null ? null : URI.create(issuer));
      Tools.requireSecureURI("jwksEndpoint", jwksEndpoint);
      Tools.requireSecureURI("logoutEndpoint", logoutEndpoint);
      Tools.requireSecureURI("tokenEndpoint", tokenEndpoint);
      Tools.requireSecureURI("userinfoEndpoint", userinfoEndpoint);

      fillIn();

      if (authorizeEndpoint == null || tokenEndpoint == null || jwksEndpoint == null) {
        throw new IllegalStateException(
            "Required endpoint unresolved — set issuer or provide explicit authorize/token/jwks endpoints");
      }

      if (!validateAccessToken && introspectionEndpoint == null) {
        throw new IllegalStateException(
            "validateAccessToken=false requires introspectionEndpoint — set explicitly or provide issuer for discovery");
      }

      return new OIDCConfig(issuer, authorizeEndpoint, tokenEndpoint, userinfoEndpoint, jwksEndpoint,
          logoutEndpoint, introspectionEndpoint, clientId, clientSecret, scopes, roleExtractor, validateAccessToken,
          publicClient, accessTokenValidator);
    }

    public Builder clientId(String value) {
      this.clientId = value;
      return this;
    }

    public Builder clientSecret(String value) {
      this.clientSecret = value;
      return this;
    }

    public Builder introspectionEndpoint(URI value) {
      this.introspectionEndpoint = value;
      return this;
    }

    public Builder issuer(String value) {
      this.issuer = value;
      return this;
    }

    public Builder jwksEndpoint(URI value) {
      this.jwksEndpoint = value;
      return this;
    }

    public Builder logoutEndpoint(URI value) {
      this.logoutEndpoint = value;
      return this;
    }

    /**
     * Marks this configuration as a public client (CLI, native, desktop, console, SPA). When {@code true},
     * {@code clientSecret} may be omitted and the token endpoint is authenticated via {@code client_id} in the form
     * body; PKCE remains required as the proof-of-possession. RFC 7662 introspection is incompatible with public
     * clients, so {@code validateAccessToken(false)} must not be combined with this setting.
     *
     * @param value {@code true} to enable public-client mode. Defaults to {@code false}.
     * @return This builder.
     */
    public Builder publicClient(boolean value) {
      this.publicClient = value;
      return this;
    }

    public Builder roleExtractor(Function<JWT, Set<String>> value) {
      this.roleExtractor = value;
      return this;
    }

    public Builder scopes(List<String> value) {
      this.scopes = value;
      return this;
    }

    public Builder tokenEndpoint(URI value) {
      this.tokenEndpoint = value;
      return this;
    }

    public Builder userinfoEndpoint(URI value) {
      this.userinfoEndpoint = value;
      return this;
    }

    public Builder validateAccessToken(boolean value) {
      this.validateAccessToken = value;
      return this;
    }

    private void fillIn() {
      if (issuer == null) {
        return;
      }

      OpenIDConnectConfiguration config;
      try {
        config = OpenIDConnect.discover(issuer);
      } catch (Exception e) {
        throw new IllegalStateException("Failed to fetch OIDC discovery document for issuer [" + issuer + "]", e);
      }

      if (authorizeEndpoint == null && config.authorizationEndpoint() != null) {
        authorizeEndpoint = URI.create(config.authorizationEndpoint());
      }

      if (tokenEndpoint == null && config.tokenEndpoint() != null) {
        tokenEndpoint = URI.create(config.tokenEndpoint());
      }

      if (userinfoEndpoint == null && config.userinfoEndpoint() != null) {
        userinfoEndpoint = URI.create(config.userinfoEndpoint());
      }

      if (jwksEndpoint == null && config.jwksURI() != null) {
        jwksEndpoint = URI.create(config.jwksURI());
      }

      if (logoutEndpoint == null && config.endSessionEndpoint() != null) {
        logoutEndpoint = URI.create(config.endSessionEndpoint());
      }

      if (introspectionEndpoint == null && config.introspectionEndpoint() != null) {
        introspectionEndpoint = URI.create(config.introspectionEndpoint());
      }
    }
  }
}
