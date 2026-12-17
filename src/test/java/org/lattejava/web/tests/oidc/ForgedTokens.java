/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.oidc;

import module java.base;

import java.security.Signature;

import static org.lattejava.web.tests.oidc.FusionAuthFixture.*;

/**
 * Builds well-formed JWTs from a real token issued by FusionAuth whose signatures do not verify against the issuer's
 * keys. Each keeps the original token's shape (three segments, valid base64url JSON) so a test exercises signature
 * verification rather than parsing.
 */
public final class ForgedTokens {
  private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

  private static final KeyPair FOREIGN_KEY = foreignKey();

  private ForgedTokens() {
  }

  /**
   * Changes the subject claim and keeps the original signature.
   */
  public static String alterSubject(String token) {
    String[] parts = token.split("\\.");
    String payload = new String(DECODER.decode(parts[1]), StandardCharsets.UTF_8);
    String altered = payload.replace(STANDARD_USER_ID, "10000000-0000-0000-0000-000000000099");
    if (altered.equals(payload)) {
      throw new IllegalStateException("The token has no subject to alter: [" + payload + "]");
    }

    return parts[0] + "." + encode(altered) + "." + parts[2];
  }

  /**
   * Keeps the original header, including the issuer's key ID, and payload, and signs them with a key the issuer does
   * not hold.
   */
  public static String signWithForeignKey(String token) {
    String[] parts = token.split("\\.");
    String signingInput = parts[0] + "." + parts[1];
    try {
      Signature signature = Signature.getInstance("SHA256withRSA");
      signature.initSign(FOREIGN_KEY.getPrivate());
      signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
      return signingInput + "." + ENCODER.encodeToString(signature.sign());
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * Replaces the header with an unsecured one and drops the signature.
   */
  public static String unsigned(String token) {
    String[] parts = token.split("\\.");
    String header = """
        {"alg":"none","typ":"JWT"}""";
    return encode(header) + "." + parts[1] + ".";
  }

  private static String encode(String json) {
    return ENCODER.encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }

  private static KeyPair foreignKey() {
    try {
      KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
      generator.initialize(2048);
      return generator.generateKeyPair();
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }
}
