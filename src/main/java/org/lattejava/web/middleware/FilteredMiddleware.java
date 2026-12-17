package org.lattejava.web.middleware;

import org.lattejava.http.server.*;
import org.lattejava.web.*;

/**
 * Runs the wrapped middleware only for requests whose path is the given prefix or below it at a slash boundary, so a
 * prefix of {@code /admin} covers {@code /admin} and {@code /admin/users} but not {@code /administrators}. Other
 * requests go straight to the next middleware in the chain.
 *
 * @author Brian Pontarelli
 */
public class FilteredMiddleware implements Middleware {
  private final Middleware middleware;
  private final String prefix;

  public FilteredMiddleware(String prefix, Middleware middleware) {
    this.middleware = middleware;
    this.prefix = prefix;
  }

  @Override
  public void handle(HTTPRequest req, HTTPResponse res, MiddlewareChain chain) throws Exception {
    // This forks and assumes that the filtered middleware will call chain.next()
    String path = req.getPath();
    boolean underPrefix = path.startsWith(prefix) &&
        (path.length() == prefix.length() || prefix.endsWith("/") || path.charAt(prefix.length()) == '/');
    if (underPrefix) {
      middleware.handle(req, res, chain);
    } else {
      chain.next(req, res);
    }
  }
}
