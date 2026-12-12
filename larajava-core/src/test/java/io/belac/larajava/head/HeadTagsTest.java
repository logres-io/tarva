package io.belac.larajava.head;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.TestClient;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HeadTagsTest {

  @Test
  void givesEachTagAKeyForInertiasClientAndRendersTheSameMarkupAsBefore() {
    try (Application app = Application.configure(Env.of(Map.of(
            "APP_NAME", "Acme", "APP_URL", "https://example.test")))
        .withRouting(r -> {
          r.get("/tags", request -> {
            merge();
            return Response.text(String.join("\n", Head.tags()));
          });
          r.get("/render", request -> {
            merge();
            return Response.text(Head.render().value());
          });
        })
        .build()) {
      TestClient http = TestClient.of(app);

      assertThat(http.get("/tags").text()).isEqualTo(String.join("\n",
          "<title data-inertia=\"title\">Post &amp; &quot;more&quot; · Acme</title>",
          "<meta data-inertia=\"description\" name=\"description\" content=\"A post.\">",
          "<meta data-inertia=\"robots\" name=\"robots\" content=\"noindex\">",
          "<link data-inertia=\"canonical\" rel=\"canonical\" href=\"http://localhost/tags\">",
          "<meta data-inertia=\"og:type\" property=\"og:type\" content=\"article\">",
          "<meta data-inertia=\"og:title\" property=\"og:title\" content=\"Post &amp; &quot;more&quot;\">",
          "<meta data-inertia=\"og:description\" property=\"og:description\" content=\"A post.\">",
          "<meta data-inertia=\"og:url\" property=\"og:url\" content=\"http://localhost/tags\">",
          "<meta data-inertia=\"twitter:card\" name=\"twitter:card\" content=\"summary\">",
          "<meta data-inertia=\"meta:viewport\" name=\"viewport\" content=\"width=device-width\">",
          "<link data-inertia=\"link:icon:/a.ico\" rel=\"icon\" href=\"/a.ico\">",
          "<link data-inertia=\"link:icon:/b.ico\" rel=\"icon\" href=\"/b.ico\">",
          // The same tag twice: the second key says where it stands, so both are distinct.
          "<meta data-inertia=\"meta:viewport:12\" name=\"viewport\" content=\"width=device-width\">",
          "<script data-inertia=\"schema:" + Integer.toHexString("{\"@type\":\"Article\"}".hashCode())
              + "\" type=\"application/ld+json\">{\"@type\":\"Article\"}</script>"));

      // Without the keys, a line each: what a Blade-style view's head helper prints.
      assertThat(http.get("/render").text())
          .startsWith("<title>Post &amp; &quot;more&quot; · Acme</title>\n"
              + "<meta name=\"description\" content=\"A post.\">\n")
          .endsWith("<script type=\"application/ld+json\">{\"@type\":\"Article\"}</script>\n")
          .doesNotContain("data-inertia");
    }
  }

  private static void merge() {
    Head.merge(Head.builder()
        .title("Post & \"more\"")
        .description("A post.")
        .robots("noindex")
        .canonicalCurrentUrl()
        .ogType("article")
        .twitterCard("summary")
        .tag(HeadTag.meta("viewport", "width=device-width"))
        .tag(HeadTag.link("icon", "/a.ico"))
        .tag(HeadTag.link("icon", "/b.ico"))
        .tag(HeadTag.meta("viewport", "width=device-width"))
        .jsonLd(Map.of("@type", "Article"))
        .build());
  }
}
