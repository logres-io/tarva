package io.belac.larajava.head;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.TestClient;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HeadMetadataTest {

  @Test
  void rendersMergedDefaultsTitlesCanonicalSocialTagsAndEscapesXss() {
    Head defaults = Head.builder()
        .description("Default description")
        .canonicalCurrentUrl("page")
        .ogType("website")
        .siteName("Larajava News")
        .twitterCard("summary_large_image")
        .build();

    Application app = Application.configure(Env.of(Map.of(
            "APP_NAME", "Larajava",
            "APP_URL", "https://example.test")))
        .withServices(HeadConfig.KEY, ctx -> HeadConfig.of(defaults))
        .withRouting(r -> {
          r.get("/posts", req -> {
            Head.merge(Head.builder()
                .title("Posts <script>")
                .ogImage("https://example.test/og.png")
                .tag(HeadTag.link("icon", "/favicon.ico"))
                .jsonLd(Map.of("@type", "Blog", "name", "</script><evil>"))
                .build());
            return Response.html(Head.render().value());
          });
          r.get("/raw-title", req -> {
            Head.merge(Head.builder()
                .title("Standalone Title")
                .titleTemplate("%s")
                .build());
            return Response.html(Head.render().value());
          });
        })
        .build();

    try (app) {
      TestClient client = TestClient.of(app);

      String html = client.get("/posts?utm_source=x&page=2").assertOk().text();
      assertThat(html)
          .contains("<title>Posts &lt;script&gt; · Larajava</title>")
          .contains("<meta name=\"description\" content=\"Default description\">")
          .contains("<link rel=\"canonical\" href=\"http://localhost/posts?page=2\">")
          .contains("<meta property=\"og:type\" content=\"website\">")
          .contains("<meta property=\"og:site_name\" content=\"Larajava News\">")
          .contains("<meta property=\"og:title\" content=\"Posts &lt;script&gt;\">")
          .contains("<meta property=\"og:image\" content=\"https://example.test/og.png\">")
          .contains("<meta name=\"twitter:card\" content=\"summary_large_image\">")
          .contains("<link rel=\"icon\" href=\"/favicon.ico\">")
          .contains("<script type=\"application/ld+json\">")
          .doesNotContain("</script><evil>")
          .contains("<\\/script>");

      String rawTitle = client.get("/raw-title").assertOk().text();
      assertThat(rawTitle).contains("<title>Standalone Title</title>");
    }
  }
}
