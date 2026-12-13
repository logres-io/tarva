package io.belac.larajava.inertia;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.broadcast.Channel;
import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.testing.TestClient;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class InertiaScrollAndLivePropsTest {

  @Test
  void scrollPropsEmitScrollMetadataAndHonorMergeIntentAndReset() {
    ScrollMetadata page2Meta = new ScrollMetadata("page", 1, 3, 2, "data");
    Map<String, Object> payload = Map.of("data", List.of("item-3", "item-4"));

    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withMiddleware(m -> m.append(InertiaMiddleware.builder().build()))
            .withRouting(
                r ->
                    r.get(
                        "/feed",
                        req ->
                            Inertia.render(
                                "Feed/Index",
                                "posts",
                                Inertia.scroll(payload, page2Meta).matchOn("id"),
                                "notifications",
                                Inertia.live(
                                    Channel.privateChannel("users.1"),
                                    "NotificationCreated",
                                    () -> List.of("hello")))))
            .build()) {
      TestClient client = TestClient.of(app);

      // Default append intent
      var appendRes = client.withHeader("X-Inertia", "true").get("/feed");
      appendRes.assertOk();
      String body = appendRes.text();
      assertThat(body)
          .contains("\"mergeProps\":[\"posts.data\"]")
          .contains("\"matchPropsOn\":[\"posts.data.id\"]")
          .contains("\"scrollProps\":{\"posts\":{\"pageName\":\"page\",\"previousPage\":1,\"nextPage\":3,\"currentPage\":2}}")
          .contains("\"liveProps\":{\"notifications\":{\"channel\":\"private-users.1\",\"event\":\"NotificationCreated\"}}");

      // Prepend intent switches merge target to prependProps
      var prependRes =
          client
              .withHeader("X-Inertia", "true")
              .withHeader("X-Inertia-Infinite-Scroll-Merge-Intent", "prepend")
              .get("/feed");
      prependRes.assertOk();
      assertThat(prependRes.text())
          .contains("\"prependProps\":[\"posts.data\"]")
          .doesNotContain("\"mergeProps\"");

      // X-Inertia-Reset clears merge directives for posts
      var resetRes =
          client
              .withHeader("X-Inertia", "true")
              .withHeader("X-Inertia-Reset", "posts")
              .get("/feed");
      resetRes.assertOk();
      assertThat(resetRes.text())
          .doesNotContain("\"mergeProps\"")
          .doesNotContain("\"prependProps\"")
          .contains("\"scrollProps\"");
    }
  }
}
