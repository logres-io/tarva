package io.belac.larajava.views.jte;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.crypt.Encrypter;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.head.Head;
import io.belac.larajava.head.HeadConfig;
import io.belac.larajava.session.SessionManager;
import io.belac.larajava.testing.TestClient;
import io.belac.larajava.validation.ValidationErrors;
import io.belac.larajava.view.Html;
import io.belac.larajava.view.ViewRegistry;
import io.belac.larajava.view.Views;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JteViewsTest {

  @Test
  void rendersJteTemplatesWithAutoEscapingRawHtmlHelpersHeadFragmentsNamespacesAndAssertions(
      @TempDir Path dir) throws Exception {
    Path viewsDir = dir.resolve("views");
    Path pkgDir = dir.resolve("pkg-billing");
    Path classesDir = dir.resolve("jte-classes");
    Files.createDirectories(viewsDir.resolve("admin"));
    Files.createDirectories(viewsDir.resolve("posts"));
    Files.createDirectories(viewsDir.resolve("vendor/billing"));
    Files.createDirectories(pkgDir);

    // 1. Nested view with head, auto-escaped text, trusted Html, auth user, route URL, shared data
    Files.writeString(viewsDir.resolve("admin/profile.jte"), """
        @param io.belac.larajava.views.jte.JteHelpers lv
        @param String title
        @param gg.jte.Content body
        @param java.util.List<io.belac.larajava.views.jte.ViewUser> users
        <!doctype html>
        <html>
        <head>${lv.head()}</head>
        <body>
          <h1>${title}</h1>
          <div class="body">${body}</div>
          <p class="support">${String.valueOf(lv.shared("supportEmail"))}</p>
          <p class="tenant">${String.valueOf(lv.shared("tenant"))}</p>
          @if(lv.auth())
            <span class="me">${lv.user(io.belac.larajava.views.jte.ViewUser.class).name()}</span>
          @endif
          <a href="${lv.route("posts.show", "post", 42)}">Post</a>
          <ul>
          @for(var u : users)
            <li>${u.name()}</li>
          @endfor
          </ul>
        </body>
        </html>
        """);

    // 2. Form view + fragment partial for HTMX / validation errors
    Files.writeString(viewsDir.resolve("posts/create.jte"), """
        @param io.belac.larajava.views.jte.JteHelpers lv
        <html><body><h1>Full Page</h1></body></html>
        """);
    Files.writeString(viewsDir.resolve("posts/create__form.jte"), """
        @param io.belac.larajava.views.jte.JteHelpers lv
        <form method="POST">
          ${lv.csrfField()}
          ${lv.methodField("PUT")}
          <input name="title" value="${lv.old("title", "Default")}">
          <input name="password" value="${lv.old("password", "never")}">
          @if(lv.hasError("title"))
            <p class="err">${lv.error("title")}</p>
          @endif
        </form>
        """);

    // 3. Static about page
    Files.writeString(viewsDir.resolve("about.jte"), """
        <h1>About Larajava</h1>
        """);

    // 4. Package namespace view + vendor override test
    Files.writeString(pkgDir.resolve("receipt.jte"), """
        <p>Package Receipt</p>
        """);
    Files.writeString(pkgDir.resolve("invoice.jte"), """
        <p>Package Invoice</p>
        """);
    Files.writeString(viewsDir.resolve("vendor/billing/invoice.jte"), """
        <p>App Overridden Invoice</p>
        """);

    Application app = Application.configure(Env.of(Map.of(
            "APP_NAME", "Larajava",
            "APP_URL", "https://app.test",
            "APP_KEY", Encrypter.generateKey(),
            "APP_DEBUG", "true")))
        .withServices(Encrypter.KEY, Encrypter::boot)
        .withServices(SessionManager.KEY, SessionManager::boot)
        .withServices(HeadConfig.KEY, ctx -> HeadConfig.of(Head.builder().description("Site").build()))
        .withServices(ViewRegistry.KEY, JteViews.builder()
            .root(viewsDir)
            .classDirectory(classesDir)
            .namespace("billing", pkgDir)
            .share("supportEmail", "help@larajava.dev")
            .boot())
        .withMiddleware(m -> m.webDefaults())
        .withRouting(r -> r.middleware("web").group(web -> {
          web.view("/about", "about");
          web.get("/posts/{post}", req -> Views.of("about")).name("posts.show");
          web.get("/admin/profile", req -> {
            Views.share("tenant", "Acme Corp");
            Head.setTitle("Admin Profile");
            return Views.make("admin.profile")
                .with("title", "Hello <script>alert(1)</script>")
                .withHtml("body", Html.raw("<strong>Trusted</strong>"))
                .with("users", List.of(new ViewUser(1L, "Ada Lovelace")))
                .toResponse();
          });
          web.get("/posts/create", req -> {
            boolean htmx = req.header("HX-Request") != null;
            ValidationErrors errs = new ValidationErrors();
            errs.add("title", "The title field is required.");
            return Views.make("posts.create")
                .fragmentIf(htmx, "form")
                .withErrors(errs)
                .withStatus(htmx ? 422 : 200)
                .toResponse();
          });
          web.get("/billing/receipt", req -> Views.of("billing::receipt"));
          web.get("/billing/invoice", req -> Views.of("billing::invoice"));
        }))
        .build();

    try (app) {
      TestClient client = TestClient.of(app);

      // 1. Static route.view
      client.get("/about")
          .assertOk()
          .assertViewIs("about")
          .assertSee("<h1>About Larajava</h1>");

      // 2. Full page with head, XSS auto-escaping, raw Html, auth user, route URL, view assertions
      String profileHtml = client.actingAs(new ViewUser(7L, "Grace Hopper"))
          .get("/admin/profile")
          .assertOk()
          .assertViewIs("admin.profile")
          .assertViewHas("title", "Hello <script>alert(1)</script>")
          .assertViewHas("users.0.name", "Ada Lovelace")
          .assertViewPresent("users")
          .assertViewMissing("secret")
          .text();
      assertThat(profileHtml)
          .contains("<title>Admin Profile · Larajava</title>")
          .contains("<meta name=\"description\" content=\"Site\">")
          .contains("<h1>Hello &lt;script&gt;alert(1)&lt;/script&gt;</h1>")
          .contains("<div class=\"body\"><strong>Trusted</strong></div>")
          .contains("<p class=\"support\">help@larajava.dev</p>")
          .contains("<p class=\"tenant\">Acme Corp</p>")
          .contains("<span class=\"me\">Grace Hopper</span>")
          .contains("href=\"http://localhost/posts/42\"")
          .contains("<li>Ada Lovelace</li>");

      // 3. Full vs fragment (HTMX) + csrfField + methodField + old() + inline 422 errors
      client.get("/posts/create")
          .assertOk()
          .assertViewIs("posts.create")
          .assertSee("Full Page");

      String formHtml = client.withHeader("HX-Request", "true")
          .withSession(Map.of("_old_input", Map.of("title", "Typed \"Title\"", "password", "secret")))
          .get("/posts/create")
          .assertUnprocessable()
          .assertViewIs("posts.create#form")
          .text();
      assertThat(formHtml)
          .contains("<input type=\"hidden\" name=\"_token\" value=\"")
          .contains("<input type=\"hidden\" name=\"_method\" value=\"PUT\">")
          .contains("value=\"Typed &#34;Title&#34;\"")
          .contains("name=\"password\" value=\"\"")
          .doesNotContain("secret")
          .contains("<p class=\"err\">The title field is required.</p>");

      // 4. Package namespace + vendor override
      client.get("/billing/receipt").assertOk().assertSee("Package Receipt");
      client.get("/billing/invoice").assertOk().assertSee("App Overridden Invoice");

      // 5. Rendering outside a request (e.g. for emails or reports) + Views.exists
      app.run(() -> {
        assertThat(Views.exists("about")).isTrue();
        assertThat(Views.exists("billing::receipt")).isTrue();
        assertThat(Views.exists("does.not.exist")).isFalse();
        assertThat(Views.render("about").value()).contains("About Larajava");
      });
    }
  }
}
