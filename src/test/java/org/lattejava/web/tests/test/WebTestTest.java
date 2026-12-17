/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.test;

import module java.base;
import module org.lattejava.web;
import module org.lattejava.web.tests;
import module org.testng;

import org.lattejava.web.test.json.*;

@Test
public class WebTestTest extends BaseWebTest {
  @DataProvider
  public static Object[][] verbs() {
    return new Object[][]{
        {"DELETE", (Function<WebTest, WebTestAsserter>) t -> t.delete("/verb"), "delete-body"},
        {"HEAD", (Function<WebTest, WebTestAsserter>) t -> t.head("/verb"), ""},
        {"OPTIONS", (Function<WebTest, WebTestAsserter>) t -> t.options("/verb"), ""},
        {"PATCH", (Function<WebTest, WebTestAsserter>) t -> t.patch("/verb"), "patch-body"},
        {"PUT", (Function<WebTest, WebTestAsserter>) t -> t.put("/verb"), "put-body"},
    };
  }

  private static Web echoServer() {
    Web web = new Web();
    web.post("/echo", (req, res) -> {
      String contentType = req.getHeader("Content-Type");
      if (contentType != null) {
        res.setHeader("X-Content-Type", contentType);
      }
      byte[] body = req.getBodyBytes();
      res.setStatus(200);
      if (body != null && body.length > 0) {
        res.getOutputStream().write(body);
      }
    });
    web.start(PORT);
    return web;
  }

  @Test
  public void form_clearRequestStateResetsForm() {
    // Use case: clearRequestState() drops form fields added earlier, so the POST goes out with an empty body.
    try (var _ = echoServer()) {
      var tester = new WebTest(PORT);
      tester.withFormField("a", "1");
      tester.clearRequestState();

      var string = new StringBodyAsserter();
      tester.post("/echo")
            .assertBodyAs(string, StringBodyAsserter::isEmpty);
    }
  }

  @Test
  public void form_repeatedKeysPreserved() {
    // Use case: A form field name added twice sends both values in order with a form-urlencoded Content-Type.
    try (var _ = echoServer()) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withFormField("k", "a")
                       .withFormField("k", "b")
                       .post("/echo")
                       .assertHeader("X-Content-Type", "application/x-www-form-urlencoded")
                       .assertBodyAs(string, s -> s.equalTo("k=a&k=b"));
    }
  }

  @Test
  public void form_specialCharactersAreEncoded() {
    // Use case: Reserved and non-ASCII characters in form field names and values are URL-encoded in the body.
    try (var _ = echoServer()) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withFormField("k 1", "a&b=c")
                       .withFormField("u", "é")
                       .post("/echo")
                       .assertBodyAs(string, s -> s.equalTo("k+1=a%26b%3Dc&u=%C3%A9"));
    }
  }

  @Test
  public void form_userContentTypeRespected() {
    // Use case: A Content-Type set by the test replaces the default, and the form body is still encoded and sent.
    try (var _ = echoServer()) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withHeader("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                       .withFormField("name", "Brian")
                       .post("/echo")
                       .assertHeader("X-Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                       .assertBodyAs(string, s -> s.equalTo("name=Brian"));
    }
  }

  @Test
  public void form_withBodyAfterFormWins() {
    // Use case: withBody() after a form field replaces the form, so the raw body and the test's Content-Type are sent.
    try (var _ = echoServer()) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withFormField("ignored", "true")
                       .withBody("raw=payload")
                       .withHeader("Content-Type", "text/plain")
                       .post("/echo")
                       .assertHeader("X-Content-Type", "text/plain")
                       .assertBodyAs(string, s -> s.equalTo("raw=payload"));
    }
  }

  @Test
  public void form_withFormAfterBodyWins() {
    // Use case: A form field added after withBody() replaces the raw body and sends a form-urlencoded Content-Type.
    try (var _ = echoServer()) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withBody("not-this")
                       .withFormField("yes", "this")
                       .post("/echo")
                       .assertHeader("X-Content-Type", "application/x-www-form-urlencoded")
                       .assertBodyAs(string, s -> s.equalTo("yes=this"));
    }
  }

  @Test
  public void form_withFormEncodesMultipleFields() {
    // Use case: withForm() sends every field of the map in iteration order with a form-urlencoded Content-Type.
    try (var _ = echoServer()) {
      var string = new StringBodyAsserter();
      var form = new LinkedHashMap<String, String>(); // Required to maintain order
      form.put("a", "1");
      form.put("b", "2");
      new WebTest(PORT).withForm(form)
                       .post("/echo")
                       .assertHeader("X-Content-Type", "application/x-www-form-urlencoded")
                       .assertBodyAs(string, s -> s.equalTo("a=1&b=2"));
    }
  }

  @Test
  public void form_withFormFieldEncodesAndSetsContentType() {
    // Use case: A single withFormField() call encodes the field and sets the form-urlencoded Content-Type.
    try (var _ = echoServer()) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withFormField("name", "Brian")
                       .post("/echo")
                       .assertHeader("X-Content-Type", "application/x-www-form-urlencoded")
                       .assertBodyAs(string, s -> s.equalTo("name=Brian"));
    }
  }

  @Test
  public void form_withFormReplacesPriorFields() {
    // Use case: withForm() replaces fields added earlier, so only the new map's fields are sent.
    try (var _ = echoServer()) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withFormField("gone", "yes")
                       .withForm(Map.of("only", "this"))
                       .post("/echo")
                       .assertBodyAs(string, s -> s.equalTo("only=this"));
    }
  }

  @Test
  public void simple() {
    // Use case: One WebTest chains several GET requests with resets between them, and string and JSON body assertions
    // pass on each response.
    try (var _ = new Web().get("/", (_, res) -> res.getWriter().write("Hello, World!"))
                          .get("/json", (_, res) -> res.getWriter().write("""
                              {"foo": "bar"}"""))
                          .start(PORT)) {
      var string = new StringBodyAsserter();
      var json = new JSONBodyAsserter();
      var tester = new WebTest(PORT);
      // First request
      tester.withURLParameter("foo", "bar")
            .withHeader("Header", "Value")
            .get("/")
            .assertBodyAs(string, s -> s.equalTo("Hello, World!"))

            // Second request
            .reset(ResetItem.Cookies, ResetItem.HttpClient)
            .withURLParameter("one", "two")
            .get("/")
            .assertBodyAs(string, s -> s.equalTo("Hello, World!"))

            // Complex body assertion
            .reset(ResetItem.Cookies, ResetItem.HttpClient)
            .withURLParameter("one", "two")
            .get("/")
            .assertBodyAs(string, s -> s.contains("Hello")
                                        .contains("World!"))

            // Custom body assertion
            .reset(ResetItem.Cookies, ResetItem.HttpClient)
            .withURLParameter("one", "two")
            .get("/json")
            .assertBodyAs(json, j -> j.hasElement("/foo")
                                      .equalTo("""
                                          {"foo": "bar"}"""));
    }
  }

  @Test
  public void url_parametersAppendToExistingQuery() {
    // Use case: URL parameters are appended to a query string already in the path, with a single separator between
    // them.
    try (var _ = new Web().get("/echo", (req, res) -> res.getWriter().write(req.getQueryString())).start(PORT)) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withURLParameter("k", "v")
                       .get("/echo?id=7")
                       .assertBodyAs(string, s -> s.equalTo("id=7&k=v"))

                       .reset()
                       .withURLParameter("k", "v")
                       .get("/echo?")
                       .assertBodyAs(string, s -> s.equalTo("k=v"))

                       .reset()
                       .withURLParameter("k", "v")
                       .get("/echo?id=7&")
                       .assertBodyAs(string, s -> s.equalTo("id=7&k=v"));
    }
  }

  @Test
  public void url_parametersSendKeyAndValue() {
    // Use case: URL parameters are sent in order as the query string of a GET.
    try (var _ = new Web().get("/echo", (req, res) -> res.getWriter().write(req.getQueryString())).start(PORT)) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withURLParameter("foo", "bar")
                       .withURLParameter("one", "two")
                       .get("/echo")
                       .assertBodyAs(string, s -> s.equalTo("foo=bar&one=two"));
    }
  }

  @Test
  public void url_specialCharactersAreEncoded() {
    // Use case: Reserved and non-ASCII characters in URL parameter names and values are encoded in the query string.
    try (var _ = new Web().get("/echo", (req, res) -> res.getWriter().write(req.getQueryString())).start(PORT)) {
      var string = new StringBodyAsserter();
      new WebTest(PORT).withURLParameter("k 1", "a&b=c")
                       .withURLParameter("u", "é")
                       .get("/echo")
                       .assertBodyAs(string, s -> s.equalTo("k+1=a%26b%3Dc&u=%C3%A9"));
    }
  }

  @Test(dataProvider = "verbs")
  public void verbs_sendMethodAndBody(String method, Function<WebTest, WebTestAsserter> verb, String body) {
    // Use case: Each verb method sends a request with that HTTP method, and the verbs that carry a body send the one
    // set on the tester.
    Handler echo = (req, res) -> {
      res.setHeader("X-Method", req.getMethod().name());
      byte[] bytes = req.getBodyBytes();
      res.setHeader("X-Body", bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8));
    };

    try (var _ = new Web().route(List.of("DELETE", "HEAD", "OPTIONS", "PATCH", "PUT"), "/verb", echo).start(PORT)) {
      var tester = new WebTest(PORT);
      if (!body.isEmpty()) {
        tester.withBody(body);
      }

      verb.apply(tester)
          .assertStatus(200)
          .assertHeader("X-Method", method)
          .assertHeader("X-Body", body);
    }
  }
}
