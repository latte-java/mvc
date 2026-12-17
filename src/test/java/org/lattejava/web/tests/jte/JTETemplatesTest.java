/*
 * Copyright (c) 2025-2026 The Latte Project
 * SPDX-License-Identifier: MIT
 */
package org.lattejava.web.tests.jte;

import module java.base;
import module java.net.http;
import module org.lattejava.web;
import module org.lattejava.web.tests;
import module org.testng;

import static org.testng.Assert.*;

@Test
public class JTETemplatesTest extends BaseWebTest {
  @Test
  public void multipleModels() throws Exception {
    // Use case: With no template name, html() resolves the template from the request path and passes each map entry as
    // a template parameter.
    try (var web = new Web()) {
      var templates = new JTETemplates(Path.of("src/test/jte"));
      var model = new Model("One");
      var model2 = new Model("Two");
      web.get("/", (req, res) -> templates.html(req, res,
              Map.of(
                  "model1", model,
                  "model2", model2
              )
          )
      );
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/");
      assertEquals(response.body(), "Template model=One model2=Two");
    }
  }

  @Test
  public void namedTemplate_multipleModels() throws Exception {
    // Use case: html() with a template name renders that template regardless of the request path, with each map entry
    // as a parameter.
    try (var web = new Web()) {
      var templates = new JTETemplates(Path.of("src/test/jte"));
      var model = new Model("One");
      var model2 = new Model("Two");
      web.get("/", (req, res) -> templates.html("named-template.jte", req, res,
              Map.of(
                  "model1", model,
                  "model2", model2
              )
          )
      );
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/");
      assertEquals(response.body(), "Template model1=One model2=Two");
    }
  }

  @Test
  public void namedTemplate_singleModel() throws Exception {
    // Use case: html() with a template name and a single object renders that template with the object as the model.
    try (var web = new Web()) {
      var templates = new JTETemplates(Path.of("src/test/jte"));
      var model = new Model("Test");
      web.get("/", (req, res) -> templates.html("named-template.jte", req, res, model));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/");
      assertEquals(response.body(), "Template with model=Test");
    }
  }

  @Test
  public void noModel() throws Exception {
    // Use case: As a handler reference, html() renders the template resolved from the request path with no parameters.
    try (var web = new Web()) {
      var templates = new JTETemplates(Path.of("src/test/jte"));
      web.get("/", templates::html);
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/");
      assertEquals(response.body(), "Template");
    }
  }

  @Test
  public void render_multipleModels() {
    // Use case: render() with a template name and a map returns the output as a String, with each map entry as a
    // template parameter.
    var templates = new JTETemplates(Path.of("src/test/jte"));
    var model1 = new Model("One");
    var model2 = new Model("Two");
    String result = templates.render("named-template.jte",
        Map.of(
            "model1", model1,
            "model2", model2
        )
    );
    assertEquals(result, "Template model1=One model2=Two");
  }

  @Test
  public void render_noModel() {
    // Use case: render() with only a template name returns the template rendered with no parameters.
    var templates = new JTETemplates(Path.of("src/test/jte"));
    String result = templates.render("index.jte");
    assertEquals(result, "Template");
  }

  @Test
  public void render_singleModel() {
    // Use case: render() with a template name and a single object returns the output with the object as the model.
    var templates = new JTETemplates(Path.of("src/test/jte"));
    var model = new Model("Test");
    String result = templates.render("named-template.jte", model);
    assertEquals(result, "Template with model=Test");
  }

  @Test
  public void singleModel() throws Exception {
    // Use case: With no template name, html() resolves the template from the request path and passes the object as the
    // model parameter.
    try (var web = new Web()) {
      var templates = new JTETemplates(Path.of("src/test/jte"));
      var model = new Model("Test");
      web.get("/", (req, res) -> templates.html(req, res, model));
      web.start(PORT);

      HttpResponse<String> response = send("GET", "/");
      assertEquals(response.body(), "Template with model=Test");
    }
  }

  @DataProvider
  public static Object[][] derivedTemplates() {
    return new Object[][]{
        {"/derived", "Derived page"},
        {"/docs/", "Docs index"},
        {"/docs/guide", "Docs guide"}
    };
  }

  @Test(dataProvider = "derivedTemplates")
  public void derivedTemplate(String path, String body) throws Exception {
    // Use case: With no template name, html() renders the template named after the request path, the index template
    // of the directory for a path ending in a slash, and sends it as UTF-8 HTML.
    try (var web = new Web()) {
      var templates = new JTETemplates(Path.of("src/test/jte"));
      web.get(path, templates::html);
      web.start(PORT);

      HttpResponse<String> response = send("GET", path);
      assertEquals(response.statusCode(), 200);
      assertEquals(response.headers().firstValue("Content-Type").orElse(null), "text/html; charset=utf-8");
      assertEquals(response.body(), body);
    }
  }

  public record Model(String name) {
  }
}
