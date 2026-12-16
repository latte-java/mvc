/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web;

import module java.base;
import module org.lattejava.http;

import org.lattejava.web.internal.*;

/**
 * Application-facing helper for reading, writing, and clearing cookies with secure-by-default attributes and optional
 * AES-256-GCM authenticated encryption. Build once at application startup via {@link #newInstance()} or
 * {@link #encryptionKeys(byte[]...)} and reuse across requests and threads.
 * <p>
 * <strong>Cookie name prefixes.</strong> A prefix is part of the cookie's name, so using one is opt-in: name the cookie
 * with it. A browser that supports the prefix refuses the cookie unless it has the attributes the prefix requires, which
 * stops another host on the domain, a plain-HTTP response or (for the {@code Http} prefixes) a script from setting or
 * replacing it. A browser that doesn't support a prefix stores the cookie as an ordinary one, so a prefix never breaks
 * an older browser; it just adds nothing there.
 * <table>
 *   <caption>Cookie name prefixes</caption>
 *   <tr><th>Prefix</th><th>Required attributes</th><th>Use it when</th><th>Browser support (December 2026)</th></tr>
 *   <tr><td>{@code __Host-}</td><td>{@code Secure}, {@code Path=/}, no {@code Domain}</td>
 *       <td>The cookie belongs to one host. The default choice for session and token cookies.</td>
 *       <td>All current browsers</td></tr>
 *   <tr><td>{@code __Secure-}</td><td>{@code Secure}</td>
 *       <td>The cookie needs a {@code Domain} to be shared across subdomains, or a path other than {@code /}.</td>
 *       <td>All current browsers</td></tr>
 *   <tr><td>{@code __Host-Http-}</td><td>The {@code __Host-} attributes and {@code HttpOnly}</td>
 *       <td>As {@code __Host-}, and the server must know that no script wrote the cookie.</td>
 *       <td>Chrome and Edge 140, Firefox 143. Not Safari.</td></tr>
 *   <tr><td>{@code __Http-}</td><td>{@code Secure}, {@code HttpOnly}</td>
 *       <td>As {@code __Secure-}, and the server must know that no script wrote the cookie.</td>
 *       <td>Chrome and Edge 140, Firefox 143. Not Safari.</td></tr>
 * </table>
 * <p>
 * The browser support column was checked in December 2026 and will age. For current support, see the compatibility
 * table in <a href="https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie">MDN's Set-Cookie
 * reference</a>.
 * <p>
 * Prefer {@code __Host-} unless the cookie has to be shared across subdomains. The two {@code Http} prefixes are newer
 * and a browser without them enforces nothing, so treat them as an extra layer rather than a guarantee. Renaming a
 * cookie to add a prefix creates a new cookie: the old one is no longer read, which signs users out if it was a session
 * or token cookie.
 * <p>
 * This class writes a prefixed cookie with the attributes its prefix requires, on write and on clear, including
 * {@code Secure} on a plain-HTTP request such as one from a TLS proxy that sends no {@code X-Forwarded-Proto}. Asking
 * for a conflicting attribute, such as a domain on a {@code __Host-} cookie, {@code secure(false)} on any of them or
 * {@code httpOnly(false)} on an {@code Http} prefix, throws {@link IllegalStateException} rather than writing a cookie
 * the browser will refuse. The prefixes are matched case-insensitively, as browsers match them.
 *
 * @author Brian Pontarelli
 */
public final class Cookies {
  private static final String HOST_HTTP_PREFIX = "__Host-Http-";
  private static final String HOST_PREFIX = "__Host-";
  private static final String HTTP_PREFIX = "__Http-";
  private static final String SECURE_PREFIX = "__Secure-";
  private final List<SecretKey> encryptionKeys;

  private Cookies(List<SecretKey> encryptionKeys) {
    this.encryptionKeys = encryptionKeys;
  }

  public static Cookies encryptionKeys(byte[]... keys) {
    if (keys.length == 0) {
      throw new IllegalArgumentException("At least one encryption key is required; use Cookies.newInstance() for the no-encryption case");
    }
    List<SecretKey> list = new ArrayList<>(keys.length);
    for (byte[] k : keys) {
      if (k.length != 32) {
        throw new IllegalArgumentException("Encryption key must be 32 bytes for AES-256: [" + k.length + "]");
      }
      list.add(new SecretKeySpec(k, "AES"));
    }
    return new Cookies(List.copyOf(list));
  }

  public static Cookies encryptionKeys(SecretKey... keys) {
    return encryptionKeys(Arrays.asList(keys));
  }

  public static Cookies encryptionKeys(List<SecretKey> keys) {
    if (keys.isEmpty()) {
      throw new IllegalArgumentException("At least one encryption key is required; use Cookies.newInstance() for the no-encryption case");
    }
    for (SecretKey k : keys) {
      if (!"AES".equals(k.getAlgorithm())) {
        throw new IllegalArgumentException("Encryption key algorithm must be [AES]: [" + k.getAlgorithm() + "]");
      }
      byte[] encoded = k.getEncoded();
      if (encoded == null || encoded.length != 32) {
        throw new IllegalArgumentException("Encryption key must be 32 bytes for AES-256: [" + (encoded == null ? "null" : encoded.length) + "]");
      }
    }
    return new Cookies(List.copyOf(keys));
  }

  public static Cookies newInstance() {
    return new Cookies(List.of());
  }

  static boolean isSecureScheme(HTTPRequest req) {
    return "https".equalsIgnoreCase(req.getScheme())
        || "https".equalsIgnoreCase(req.getHeader("X-Forwarded-Proto"));
  }

  /**
   * Applies the attributes a prefixed cookie name requires, throwing when the caller asked for one that conflicts.
   *
   * @param c        The cookie, with its path, domain and {@code HttpOnly} already set.
   * @param explicit The caller's explicit {@code Secure} choice, or {@code null} to follow the request scheme.
   * @param req      The request, used for the scheme when there is no explicit choice.
   */
  static void applySecureAndPrefixRules(Cookie c, Boolean explicit, HTTPRequest req) {
    // A __Host-Http- name also starts with __Host-, so it gets both sets of rules.
    boolean host = hasPrefix(c.name, HOST_PREFIX);
    boolean http = hasPrefix(c.name, HTTP_PREFIX) || hasPrefix(c.name, HOST_HTTP_PREFIX);
    if (host || http || hasPrefix(c.name, SECURE_PREFIX)) {
      if (Boolean.FALSE.equals(explicit)) {
        throw new IllegalStateException("Cookie [" + c.name + "] has a prefix that requires Secure, but secure(false) was set");
      }

      if (host && c.domain != null) {
        throw new IllegalStateException("Cookie [" + c.name + "] has the [" + HOST_PREFIX + "] prefix, which forbids a domain, but the domain is [" + c.domain + "]");
      }

      if (host && !"/".equals(c.path)) {
        throw new IllegalStateException("Cookie [" + c.name + "] has the [" + HOST_PREFIX + "] prefix, which requires the path [/], but the path is [" + c.path + "]");
      }

      if (http && !c.httpOnly) {
        throw new IllegalStateException("Cookie [" + c.name + "] has a prefix that requires HttpOnly, but httpOnly(false) was set");
      }

      c.setSecure(true);
      return;
    }

    c.setSecure(explicit != null ? explicit : isSecureScheme(req));
  }

  private static boolean hasPrefix(String name, String prefix) {
    return name.regionMatches(true, 0, prefix, 0, prefix.length());
  }

  public ClearBuilder clear(String name) {
    return new ClearBuilder(name);
  }

  public ReadBuilder read(String name) {
    return new ReadBuilder(this, name);
  }

  public PlainWriteBuilder write(String name, String value) {
    return new PlainWriteBuilder(this, name, value);
  }

  public static final class ClearBuilder {
    private final String name;
    private String domain;
    private String path = "/";

    ClearBuilder(String name) {
      this.name = name;
    }

    public ClearBuilder domain(String d) {
      this.domain = d;
      return this;
    }

    public void from(HTTPRequest req, HTTPResponse res) {
      Cookie c = new Cookie(name, "");
      c.setPath(path);
      if (domain != null) {
        c.setDomain(domain);
      }
      c.setHttpOnly(true);
      c.setSameSite(Cookie.SameSite.Strict);
      applySecureAndPrefixRules(c, null, req);
      c.setMaxAge(0L);
      res.addCookie(c);
    }

    public ClearBuilder path(String p) {
      this.path = p;
      return this;
    }
  }

  public static final class EncryptedReadBuilder extends ReadBuilder {
    EncryptedReadBuilder(Cookies cookies, String name) {
      super(cookies, name);
    }

    @Override
    public EncryptedReadBuilder encrypted() {
      return this;
    }

    @Override
    public String from(HTTPRequest req) {
      Cookie c = req.getCookie(name);
      if (c == null) {
        return null;
      }
      return CookieCrypto.decrypt(cookies.encryptionKeys, name, c.value);
    }
  }

  public static final class EncryptedWriteBuilder extends WriteBuilder<EncryptedWriteBuilder> {
    EncryptedWriteBuilder(WriteBuilder<?> src) {
      super(src);
    }

    @Override
    public EncryptedWriteBuilder encrypted() {
      return this;
    }

    @Override
    public void to(HTTPRequest req, HTTPResponse res) {
      String wire = CookieCrypto.encrypt(cookies.encryptionKeys.getFirst(), name, value);
      res.addCookie(buildCookie(req, wire));
    }

    @Override
    protected EncryptedWriteBuilder self() {
      return this;
    }
  }

  public static final class PlainWriteBuilder extends WriteBuilder<PlainWriteBuilder> {
    PlainWriteBuilder(Cookies cookies, String name, String value) {
      super(cookies, name, value);
    }

    @Override
    public void to(HTTPRequest req, HTTPResponse res) {
      res.addCookie(buildCookie(req, value));
    }

    @Override
    protected PlainWriteBuilder self() {
      return this;
    }
  }

  public static class ReadBuilder {
    final Cookies cookies;
    final String name;

    ReadBuilder(Cookies cookies, String name) {
      this.cookies = cookies;
      this.name = name;
    }

    public EncryptedReadBuilder encrypted() {
      if (cookies.encryptionKeys.isEmpty()) {
        throw new IllegalStateException("Cookies helper was not configured with encryption keys");
      }
      return new EncryptedReadBuilder(cookies, name);
    }

    public String from(HTTPRequest req) {
      Cookie c = req.getCookie(name);
      return c != null ? c.value : null;
    }
  }

  public static abstract class WriteBuilder<T extends WriteBuilder<T>> {
    final Cookies cookies;
    final String name;
    final String value;
    String domain;
    boolean httpOnly = true;
    Duration maxAge;
    String path = "/";
    Cookie.SameSite sameSite = Cookie.SameSite.Strict;
    Boolean secure;

    WriteBuilder(Cookies cookies, String name, String value) {
      this.cookies = cookies;
      this.name = name;
      this.value = value;
    }

    WriteBuilder(WriteBuilder<?> src) {
      this.cookies = src.cookies;
      this.name = src.name;
      this.value = src.value;
      this.domain = src.domain;
      this.httpOnly = src.httpOnly;
      this.maxAge = src.maxAge;
      this.path = src.path;
      this.sameSite = src.sameSite;
      this.secure = src.secure;
    }

    public T domain(String d) {
      this.domain = d;
      return self();
    }

    public EncryptedWriteBuilder encrypted() {
      if (cookies.encryptionKeys.isEmpty()) {
        throw new IllegalStateException("Cookies helper was not configured with encryption keys");
      }
      return new EncryptedWriteBuilder(this);
    }

    public T httpOnly(boolean b) {
      this.httpOnly = b;
      return self();
    }

    public T maxAge(Duration d) {
      this.maxAge = d;
      return self();
    }

    public T path(String p) {
      this.path = p;
      return self();
    }

    public T sameSite(Cookie.SameSite s) {
      this.sameSite = s;
      return self();
    }

    public T secure(boolean b) {
      this.secure = b;
      return self();
    }

    public abstract void to(HTTPRequest req, HTTPResponse res);

    Cookie buildCookie(HTTPRequest req, String wireValue) {
      Cookie c = new Cookie(name, wireValue);
      c.setPath(path);
      if (domain != null) {
        c.setDomain(domain);
      }
      c.setHttpOnly(httpOnly);
      c.setSameSite(sameSite);
      applySecureAndPrefixRules(c, secure, req);
      if (maxAge != null) {
        c.setMaxAge(maxAge.toSeconds());
      }
      return c;
    }

    protected abstract T self();
  }
}
