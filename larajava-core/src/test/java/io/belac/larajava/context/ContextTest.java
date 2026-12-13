package io.belac.larajava.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import io.belac.larajava.http.Response;
import io.belac.larajava.testing.TestClient;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class ContextTest {

  @Test
  void scopeIsolatesVisibleHiddenAndStacks() {
    assertThat(Context.all()).isEmpty();
    assertThat(Context.isBound()).isFalse();
    assertThatThrownBy(() -> Context.add("k", "v")).isInstanceOf(IllegalStateException.class);

    Context.scope(
        () -> {
          Context.add("trace_id", "abc-123");
          Context.addIf("trace_id", "should-not-overwrite");
          Context.addIf("tenant", "acme");
          Context.addHidden("secret_token", "tok-999");
          Context.push("breadcrumbs", "auth", "controller");

          assertThat(Context.get("trace_id", String.class)).isEqualTo("abc-123");
          assertThat(Context.get("tenant")).isEqualTo("acme");
          assertThat(Context.getHidden("secret_token")).isEqualTo("tok-999");
          assertThat(Context.all()).containsEntry("trace_id", "abc-123");
          assertThat(Context.all()).doesNotContainKey("secret_token");
          assertThat(Context.all()).containsEntry("breadcrumbs", List.of("auth", "controller"));
          assertThat(Context.only("tenant")).containsOnlyKeys("tenant");
          assertThat(Context.except("tenant")).doesNotContainKey("tenant");

          Context.forget("tenant");
          Context.forgetHidden("secret_token");
          assertThat(Context.has("tenant")).isFalse();
          assertThat(Context.hasHidden("secret_token")).isFalse();
        });

    assertThat(Context.all()).isEmpty();
  }

  @Test
  void anchorsAutomaticallyToHttpRequestScope() {
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withRouting(
                r ->
                    r.get(
                        "/ctx",
                        req -> {
                          Context.add("req_user", "42");
                          Context.addHidden("internal", "yes");
                          return Response.json(
                              Map.of(
                                  "visible", Context.all(),
                                  "hidden", Context.getHidden("internal")));
                        }))
            .build()) {
      var res = TestClient.of(app).get("/ctx");
      res.assertOk();
      assertThat(res.text()).contains("\"req_user\":\"42\"").contains("\"hidden\":\"yes\"");
      assertThat(Context.all()).isEmpty();
    }
  }
}
