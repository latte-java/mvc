/*
 * Copyright (c) 2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests;

import module java.base;
import module org.lattejava.http;
import module org.lattejava.web;
import module org.testng;

import java.nio.file.Files;
import java.util.Objects;

import static org.testng.Assert.*;

/**
 * Tests the Messages lookup helper against the properties files under {@code src/test/projects/message-bundles/web}.
 *
 * @author Brian Pontarelli
 */
public class MessagesTest extends BaseWebTest {
  private static final Path WEB_DIR = Path.of("src/test/projects/message-bundles/web");

  @DataProvider
  public static Object[][] invalidArguments() {
    var request = new HTTPRequest(new HTTPContext(WEB_DIR), "", "http", PORT, "127.0.0.1");
    var messages = new Messages(WEB_DIR, "/", Locale.ENGLISH);
    return new Object[][]{
        // Request constructors.
        {(ThrowingRunnable) () -> new Messages((HTTPRequest) null), NullPointerException.class, "req must not be null"},
        {(ThrowingRunnable) () -> new Messages((HTTPRequest) null, Locale.ENGLISH), NullPointerException.class,
            "req must not be null"},
        {(ThrowingRunnable) () -> new Messages(request, null), NullPointerException.class, "locale must not be null"},
        {(ThrowingRunnable) () -> new Messages(new HTTPRequest()), IllegalStateException.class,
            "The request has no HTTPContext, so the messages directory cannot be located"},

        // Constructors without a request.
        {(ThrowingRunnable) () -> new Messages((String) null), NullPointerException.class, "path must not be null"},
        {(ThrowingRunnable) () -> new Messages((String) null, null), NullPointerException.class,
            "path must not be null"},
        {(ThrowingRunnable) () -> new Messages("/", null), NullPointerException.class, "locale must not be null"},
        {(ThrowingRunnable) () -> new Messages((Path) null, null), NullPointerException.class,
            "baseDir must not be null"},
        {(ThrowingRunnable) () -> new Messages(WEB_DIR, null), NullPointerException.class, "path must not be null"},
        {(ThrowingRunnable) () -> new Messages(null, null, null), NullPointerException.class,
            "baseDir must not be null"},
        {(ThrowingRunnable) () -> new Messages(null, "/", Locale.ENGLISH), NullPointerException.class,
            "baseDir must not be null"},
        {(ThrowingRunnable) () -> new Messages(WEB_DIR, null, Locale.ENGLISH), NullPointerException.class,
            "path must not be null"},
        {(ThrowingRunnable) () -> new Messages(WEB_DIR, "/", null), NullPointerException.class,
            "locale must not be null"},

        // Lookups.
        {(ThrowingRunnable) () -> messages.find(null), NullPointerException.class, "key must not be null"},
        {(ThrowingRunnable) () -> messages.get(null), NullPointerException.class, "key must not be null"},
        {(ThrowingRunnable) () -> messages.has(null), NullPointerException.class, "key must not be null"}
    };
  }

  private static Object argument(String value) {
    try {
      return Double.parseDouble(value);
    } catch (NumberFormatException e) {
      return value;
    }
  }

  private static void respond(HTTPResponse res, String body) throws IOException {
    res.setStatus(200);
    res.setContentType("text/plain; charset=utf-8");
    res.getWriter().write(body);
    res.getWriter().flush();
  }

  private static long usedHeap() {
    for (int i = 0; i < 3; i++) {
      System.gc();
    }
    Runtime runtime = Runtime.getRuntime();
    return runtime.totalMemory() - runtime.freeMemory();
  }

  @Test
  public void cache_doesNotGrowWithRequestPaths() {
    // Use case: Many requests for distinct long paths, some naming no message file and some reaching an existing file
    // through dot segments, leave nothing behind in the message cache.
    try (var _ = messagesServer()) {
      var tester = new WebTest(PORT);
      String filler = "a".repeat(100_000);
      IntConsumer requests = offset -> {
        for (int i = offset; i < offset + 150; i++) {
          tester.withHeader("X-Key", "title")
                .get("/" + i + filler)
                .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Home"))
                .reset(ResetItem.Request);
          tester.withHeader("X-Key", "title")
                .get("/" + i + filler + "/../admin/users/edit")
                .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Edit User"))
                .reset(ResetItem.Request);
        }
      };

      // Warm up so class loading and buffers are not counted
      requests.accept(0);
      long before = usedHeap();
      requests.accept(1_000);
      long retained = usedHeap() - before;
      assertTrue(retained < 20L * 1024 * 1024, "The message cache retained [" + retained + "] bytes");
    }
  }

  @Test
  public void constructor_explicitLocaleOverridesRequest() {
    // Use case: An explicit locale passed to the constructor overrides the request's Accept-Language.
    try (var web = new Web()) {
      web.baseDir(WEB_DIR)
         .get("/admin/users/edit", (req, res) -> respond(res, new Messages(req, Locale.GERMAN).get("save")))
         .start(PORT);

      new WebTest(PORT).withHeader("Accept-Language", "en")
                       .get("/admin/users/edit")
                       .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Speichern"));
    }
  }

  @Test(dataProvider = "invalidArguments")
  public void constructor_rejectsInvalidArguments(ThrowingRunnable call, Class<? extends RuntimeException> type,
                                                  String message) {
    // Use case: Every constructor and lookup throws NullPointerException naming a null argument, and a request with no
    // server context throws IllegalStateException.
    var e = expectThrows(type, call);
    assertEquals(e.getMessage(), message);
  }

  @Test
  public void constructor_withoutRequest() {
    // Use case: Messages built from a directory, path and locale without a request resolves keys by the same locale and
    // path rules as a request.
    // Lookups follow the locale chain and then the parent levels
    assertEquals(new Messages(WEB_DIR, "/admin/users/edit", Locale.ENGLISH).get("save"), "Save");
    assertEquals(new Messages(WEB_DIR, "/admin/users/edit", Locale.GERMAN).get("save"), "Speichern");
    assertEquals(new Messages(WEB_DIR, "/admin/users/edit", Locale.GERMANY).get("save"), "Speichern (DE)");
    assertEquals(new Messages(WEB_DIR, "/admin/users/edit", Locale.GERMANY).get("title"), "Edit User");
    assertEquals(new Messages(WEB_DIR, "/admin/users/edit", Locale.GERMANY).get("shared"), "admin-de");
    assertEquals(new Messages(WEB_DIR, "/admin/users/", Locale.ENGLISH).get("title"), "Users");
    assertEquals(new Messages(WEB_DIR, "/admin/users", Locale.ENGLISH).get("title"), "Admin");
    assertEquals(new Messages(WEB_DIR, "/", Locale.US).get("greeting", "Brian"), "Hello Brian");
    assertEquals(new Messages(WEB_DIR, "/", Locale.GERMANY).get("count", 1234.5), "Total 1.234,5");

    // find, has, and locale
    Messages messages = new Messages(WEB_DIR, "/admin/users/edit", Locale.GERMAN);
    assertNull(messages.find("nope"));
    assertTrue(messages.has("save"));
    assertFalse(messages.has("nope"));
    assertEquals(messages.locale(), Locale.GERMAN);
    assertThrows(MissingMessageException.class, () -> messages.get("nope"));

    // The two-argument form uses the JVM default locale
    Messages defaulted = new Messages(WEB_DIR, "/admin/users/edit");
    assertEquals(defaulted.locale(), Locale.getDefault());
    assertEquals(defaulted.get("save"), new Messages(WEB_DIR, "/admin/users/edit", Locale.getDefault()).get("save"));

    // A missing directory defines nothing
    assertNull(new Messages(WEB_DIR.resolve("nowhere"), "/", Locale.ENGLISH).find("title"));
  }

  @Test
  public void constructor_withoutRequestMatchesServer() {
    // Use case: Messages built straight from the files gives a test the same text the server renders, for both an
    // explicit locale and the default locale.
    try (var _ = messagesServer()) {
      // The intended use: fetch the expected text from the files and compare it to what the server rendered
      Messages german = new Messages(WEB_DIR, "/admin/users/edit", Locale.GERMAN);
      Messages defaulted = new Messages(WEB_DIR, "/admin/users/edit");
      var tester = new WebTest(PORT);
      // A localized request matches the lookup for that locale
      tester.withHeader("Accept-Language", "de")
            .withHeader("X-Key", "save")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo(german.get("save")))
            .assertHeader("X-Title", german.get("title"))
            .reset(ResetItem.Request);
      // A request with no Accept-Language matches the default-locale lookup and locale
      tester.withHeader("X-Key", "save")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo(defaulted.get("save")))
            .assertHeader("X-Locale", defaulted.locale().toString());
    }
  }

  @Test
  public void find_missingReturnsNull() {
    // Use case: find returns null for a key defined nowhere and the value for a key that is defined.
    try (var _ = messagesServer()) {
      var tester = new WebTest(PORT);
      tester.withHeader("X-Key", "nope")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("null"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Home"));
    }
  }

  @Test
  public void get_argumentsFormatWithMessageFormat() {
    // Use case: Arguments are formatted with MessageFormat using the request locale's conventions.
    try (var _ = messagesServer()) {
      var tester = new WebTest(PORT);
      // An English request formats with English conventions
      tester.withHeader("Accept-Language", "en-US")
            .withHeader("X-Key", "greeting")
            .withHeader("X-Args", "Brian")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Hello Brian"))
            .reset(ResetItem.Request);
      tester.withHeader("Accept-Language", "en-US")
            .withHeader("X-Key", "count")
            .withHeader("X-Args", "1234.5")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Total 1,234.5"))
            .reset(ResetItem.Request);
      // A German request formats with German conventions
      tester.withHeader("Accept-Language", "de-DE")
            .withHeader("X-Key", "greeting")
            .withHeader("X-Args", "Brian")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Hallo Brian"))
            .reset(ResetItem.Request);
      tester.withHeader("Accept-Language", "de-DE")
            .withHeader("X-Key", "count")
            .withHeader("X-Args", "1234.5")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Total 1.234,5"));
    }
  }

  @Test
  public void get_emptyValueIsDefined() {
    // Use case: A key with an empty value still counts as defined: find returns an empty string and has returns true.
    try (var _ = messagesServer()) {
      var tester = new WebTest(PORT);
      tester.withHeader("X-Key", "empty")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), StringBodyAsserter::isEmpty)
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "empty")
            .withHeader("X-Mode", "has")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("true"));
    }
  }

  @Test
  public void get_localeChainWithinEachLevel() {
    // Use case: Within each path level the lookup walks the locale chain from most to least specific, and a nearer
    // level wins over a farther one regardless of locale.
    try (var _ = messagesServer()) {
      var tester = new WebTest(PORT);
      // Each requested locale resolves through its chain, falling back to the root file
      tester.withHeader("Accept-Language", "en")
            .withHeader("X-Key", "save")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Save"))
            .reset(ResetItem.Request);
      tester.withHeader("Accept-Language", "de")
            .withHeader("X-Key", "save")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Speichern"))
            .reset(ResetItem.Request);
      tester.withHeader("Accept-Language", "de-DE")
            .withHeader("X-Key", "save")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Speichern (DE)"))
            .reset(ResetItem.Request);
      tester.withHeader("Accept-Language", "de-AT")
            .withHeader("X-Key", "save")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Speichern"))
            .reset(ResetItem.Request);
      tester.withHeader("Accept-Language", "fr, de;q=0.5")
            .withHeader("X-Key", "save")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Save"))
            .reset(ResetItem.Request);

      // The leaf's root file beats the site's German file
      tester.withHeader("Accept-Language", "de-DE")
            .withHeader("X-Key", "title")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Edit User"))
            .reset(ResetItem.Request);

      // A German parent beats that parent's root file
      tester.withHeader("Accept-Language", "de-DE")
            .withHeader("X-Key", "shared")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("admin-de"))
            .reset(ResetItem.Request);
      tester.withHeader("Accept-Language", "en")
            .withHeader("X-Key", "shared")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("admin"));
    }
  }

  @Test
  public void get_missingThrows() {
    // Use case: get on a key defined nowhere throws MissingMessageException carrying the key, with a message naming the
    // key, path and locale.
    try (var _ = messagesServer()) {
      new WebTest(PORT).withHeader("Accept-Language", "en-US")
                       .withHeader("X-Key", "nope")
                       .withHeader("X-Mode", "get")
                       .get("/admin/users/edit")
                       .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo(
                           "missing:nope:No message for key [nope] under path [/admin/users/edit] for locale [en_US]"));
    }
  }

  @Test
  public void get_noArgumentsReturnsVerbatim() {
    // Use case: Without arguments a value skips MessageFormat and comes back verbatim, including apostrophes, braces
    // and non-ASCII characters.
    try (var _ = messagesServer()) {
      var tester = new WebTest(PORT);
      tester.withHeader("X-Key", "apostrophe")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Don't panic"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "braces")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Use {curly} braces"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "utf8")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Grüße ✓"));
    }
  }

  @Test
  public void get_pathHierarchy() {
    // Use case: The request path selects the most specific bundle file, falling back to its directory's index and then
    // the nearest parent's. Keys missing at the leaf resolve from parent levels up to the root.
    try (var _ = messagesServer()) {
      var tester = new WebTest(PORT);
      // Each path resolves its title from the expected bundle
      tester.withHeader("X-Key", "title")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Home"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/other")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Home"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/admin")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Home"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/admin/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Admin"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/admin/other")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Admin"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/admin/users")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Admin"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/admin/users/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Users"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/admin/users/new")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Users"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Edit User"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/admin/users/edit/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Users"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "title")
            .get("/admin/users/index")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Users"))
            .reset(ResetItem.Request);

      // Keys fall through to the parents
      tester.withHeader("X-Key", "shared")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("admin"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "greeting")
            .withHeader("X-Args", "Brian")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Hello Brian"));
    }
  }

  @Test
  public void get_pathTraversalStaysInsideDirectory() {
    // Use case: An encoded parent-directory segment in the request path can't reach files outside the messages
    // directory and resolves to the root bundle.
    try (var _ = messagesServer()) {
      new WebTest(PORT).withHeader("X-Key", "title")
                       .get("/%2e%2e/secret")
                       .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Home"));
    }
  }

  @Test
  public void has() {
    // Use case: has returns true for a key defined at the request's path level and false when the key exists only at a
    // deeper level.
    try (var _ = messagesServer()) {
      var tester = new WebTest(PORT);
      tester.withHeader("X-Key", "save")
            .withHeader("X-Mode", "has")
            .get("/admin/users/edit")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("true"))
            .reset(ResetItem.Request);
      tester.withHeader("X-Key", "save")
            .withHeader("X-Mode", "has")
            .get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("false"));
    }
  }

  @Test
  public void jte() {
    // Use case: A JTE template looks up messages in the request's locale and HTML-escapes message arguments.
    try (var web = new Web()) {
      var templates = new JTETemplates(WEB_DIR.resolve("templates"));
      web.baseDir(WEB_DIR)
         .get("/", (req, res) -> templates.html("messages.jte", req, res, Map.of()))
         .start(PORT);

      new WebTest(PORT).withHeader("Accept-Language", "de")
                       .get("/")
                       .assertBodyAs(new StringBodyAsserter(),
                           s -> s.equalTo("<h1>Startseite</h1><p>Hallo &lt;Brian&gt;</p>\n"));
    }
  }

  @Test
  public void middleware() {
    // Use case: A global middleware reads the title and locale from Messages built from the request.
    try (var _ = messagesServer()) {
      new WebTest(PORT).withHeader("Accept-Language", "de")
                       .withHeader("X-Key", "title")
                       .get("/admin/users/edit")
                       .assertStatus(200)
                       .assertHeader("X-Title", "Edit User")
                       .assertHeader("X-Locale", "de");
    }
  }

  @Test
  public void missingDirectory() {
    // Use case: With no messages directory, has returns false and find returns null without throwing.
    try (var web = new Web()) {
      web.baseDir(WEB_DIR.resolve("nowhere"))
         .get("/", (req, res) -> {
           Messages messages = new Messages(req);
           respond(res, messages.has("title") + ":" + messages.find("title"));
         })
         .start(PORT);

      new WebTest(PORT).get("/")
                       .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("false:null"));
    }
  }

  @Test
  public void reload() throws IOException {
    // Use case: Message files that change on disk while the server runs are picked up on the next request, whether
    // modified, deleted or recreated.
    Path baseDir = Files.createTempDirectory("messages");
    try (var web = new Web()) {
      // Write the initial bundle and serve it
      Path file = baseDir.resolve(Messages.DIRECTORY).resolve("index.properties");
      Files.createDirectories(file.getParent());
      Files.writeString(file, "title=One\n");

      web.baseDir(baseDir)
         .get("/", (req, res) -> respond(res, String.valueOf(new Messages(req).find("title"))))
         .start(PORT);

      var tester = new WebTest(PORT);
      tester.get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("One"))
            .reset(ResetItem.Request);

      // Same size, newer time
      Files.writeString(file, "title=Two\n");
      Files.setLastModifiedTime(file, FileTime.from(Instant.now().plusSeconds(5)));
      tester.get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Two"))
            .reset(ResetItem.Request);

      // Different size
      Files.writeString(file, "title=Three\n");
      tester.get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Three"))
            .reset(ResetItem.Request);

      // Deleted
      Files.delete(file);
      tester.get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("null"))
            .reset(ResetItem.Request);

      // Recreated
      Files.writeString(file, "title=Four\n");
      tester.get("/")
            .assertBodyAs(new StringBodyAsserter(), s -> s.equalTo("Four"));
    } finally {
      try (var paths = Files.walk(baseDir)) {
        paths.sorted(Comparator.reverseOrder()).forEach(path -> {
          try {
            Files.delete(path);
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        });
      }
    }
  }

  /**
   * Builds a Web whose base directory is the message-bundles project. A global middleware proves middleware access by
   * echoing the page title and locale as headers. A missing handler answers any path by looking up the key in the
   * {@code X-Key} header and writing the result as the body. {@code X-Args} supplies comma-separated MessageFormat
   * arguments (numeric values are passed as numbers) and {@code X-Mode} selects {@code find} (the default),
   * {@code get}, or {@code has}.
   */
  private Web messagesServer() {
    return new Web().baseDir(WEB_DIR)
                    .install((req, res, chain) -> {
                      Messages messages = new Messages(req);
                      res.setHeader("X-Title", messages.get("title"));
                      res.setHeader("X-Locale", messages.locale().toString());
                      chain.next(req, res);
                    })
                    .missingHandler((req, res) -> {
                      Messages messages = new Messages(req);
                      String key = req.getHeader("X-Key");
                      String argsHeader = req.getHeader("X-Args");
                      Object[] args = argsHeader == null
                          ? new Object[0]
                          : Arrays.stream(argsHeader.split(",")).map(MessagesTest::argument).toArray();
                      String mode = Objects.requireNonNullElse(req.getHeader("X-Mode"), "find");
                      String result;
                      try {
                        result = switch (mode) {
                          case "get" -> messages.get(key, args);
                          case "has" -> String.valueOf(messages.has(key));
                          default -> String.valueOf(messages.find(key, args));
                        };
                      } catch (MissingMessageException e) {
                        result = "missing:" + e.key() + ":" + e.getMessage();
                      }
                      respond(res, result);
                    })
                    .start(PORT);
  }
}
