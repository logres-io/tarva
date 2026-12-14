package dev.seroni.inertia;

import static org.assertj.core.api.Assertions.assertThat;

import dev.seroni.config.Env;
import dev.seroni.foundation.Application;
import dev.seroni.http.Headers;
import dev.seroni.http.Method;
import dev.seroni.http.Request;
import dev.seroni.testing.TestClient;
import java.lang.management.ManagementFactory;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class InertiaPolishAndBudgetTest {

  private static final com.sun.management.ThreadMXBean THREADS =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

  @Test
  void typedPageRecordAndDevToolsRecorderWorkTogether() {
    InertiaDevTools devTools = new InertiaDevTools(10);
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withMiddleware(
                m -> {
                  m.append(devTools);
                  m.append(InertiaMiddleware.builder().build());
                })
            .withRouting(
                r -> {
                  r.get("/dashboard", req -> Inertia.render(new SampleDashboardPage("Ada", 3)));
                  r.get("/_inertia/devtools", devTools.handler());
                })
            .build()) {
      TestClient client = TestClient.of(app);
      var res = client.withHeader("X-Inertia", "true").get("/dashboard");
      res.assertOk();
      assertThat(res.text())
          .contains("\"component\":\"Dashboard/Index\"")
          .contains("\"user\":\"Ada\"")
          .contains("\"unreadCount\":3");

      assertThat(devTools.entries()).hasSize(1);
      InertiaDevToolsEntry entry = devTools.entries().getFirst();
      assertThat(entry.component()).isEqualTo("Dashboard/Index");
      assertThat(entry.status()).isEqualTo(200);
      assertThat(entry.propKeys()).contains("user", "unreadCount", "errors", "head");

      var dt = client.get("/_inertia/devtools");
      dt.assertOk();
      assertThat(dt.text()).contains("\"component\":\"Dashboard/Index\"");
    }
  }

  @Test
  void inertiaJsonRenderStaysWithinAllocationBudget() {
    try (Application app =
        Application.configure(Env.of(Map.of("APP_ENV", "testing")))
            .withMiddleware(m -> m.append(InertiaMiddleware.builder().build()))
            .withRouting(
                r -> r.get("/dash", req -> Inertia.render(new SampleDashboardPage("Ada", 3))))
            .build()) {
      Headers headers = Headers.of("Host", "localhost", "X-Inertia", "true");
      Request req = Request.of(Method.GET, "/dash", headers, new byte[0], null);
      for (int i = 0; i < 10_000; i++) {
        app.handle(req);
      }
      int runs = 10_000;
      long tid = Thread.currentThread().threadId();
      long before = THREADS.getThreadAllocatedBytes(tid);
      for (int i = 0; i < runs; i++) {
        app.handle(req);
      }
      long bytesPerReq = (THREADS.getThreadAllocatedBytes(tid) - before) / runs;
      assertThat(bytesPerReq).as("bytes per Inertia JSON visit").isLessThan(12_000L);
    }
  }
}
