/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.oidc;

import module java.base;
import module org.lattejava.jwt;
import module org.testng;

import org.lattejava.web.oidc.*;

import static org.testng.Assert.*;

/**
 * Unit tests for {@link Authorizer} built-in factories.
 *
 * @author Brian Pontarelli
 */
public class AuthorizerTest {
  private static final Function<JWT, Set<String>> ROLES =
      jwt -> new HashSet<>(jwt.getList("roles", String.class));

  @Test
  public void emptyRolesRejected() {
    // Use case: Building either role authorizer with no role names throws IllegalArgumentException.
    assertThrows(IllegalArgumentException.class, () -> Authorizer.hasAnyRole(ROLES));
    assertThrows(IllegalArgumentException.class, () -> Authorizer.hasAllRoles(ROLES));
  }

  @Test
  public void hasAllRoles_allPresent_passes() {
    // Use case: An all-roles authorizer allows a JWT that has every required role.
    JWT jwt = JWT.builder().claim("roles", List.of("user", "moderator")).build();
    assertTrue(Authorizer.hasAllRoles(ROLES, "user", "moderator").authorize(null, jwt));
  }

  @Test
  public void hasAllRoles_missingOne_fails() {
    // Use case: An all-roles authorizer denies a JWT that's missing one of the required roles.
    JWT jwt = JWT.builder().claim("roles", List.of("user", "moderator")).build();
    assertFalse(Authorizer.hasAllRoles(ROLES, "user", "admin").authorize(null, jwt));
  }

  @Test
  public void hasAnyRole_atLeastOnePresent_passes() {
    // Use case: An any-role authorizer allows a JWT that has at least one of the accepted roles.
    JWT jwt = JWT.builder().claim("roles", List.of("user", "moderator")).build();
    assertTrue(Authorizer.hasAnyRole(ROLES, "admin", "moderator").authorize(null, jwt));
  }

  @Test
  public void hasAnyRole_nonePresent_fails() {
    // Use case: An any-role authorizer denies a JWT that has none of the accepted roles.
    JWT jwt = JWT.builder().claim("roles", List.of("user", "moderator")).build();
    assertFalse(Authorizer.hasAnyRole(ROLES, "admin").authorize(null, jwt));
  }
}
