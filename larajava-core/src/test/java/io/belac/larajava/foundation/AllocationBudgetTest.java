package io.belac.larajava.foundation;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.config.Env;
import io.belac.larajava.http.Headers;
import io.belac.larajava.http.Method;
import io.belac.larajava.http.Request;
import io.belac.larajava.http.Response;
import java.lang.management.ManagementFactory;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/// Guards the bytes the framework allocates per request, from `Application.handle` in to the
/// response out: scope binding, global middleware, routing, the handler and the request id.
///
/// The budgets are about twice what was measured (see docs/performance.md), so they catch a
/// regression such as a new per-request map or list, not noise. Measured on the calling
/// platform thread, because the JVM does not report allocation per virtual thread.
class AllocationBudgetTest {

  private static final com.sun.management.ThreadMXBean THREADS =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
  private static final Headers HEADERS =
      Headers.of("Host", "localhost", "Accept", "*/*", "User-Agent", "budget-test");
  private static final Response PREBUILT = Response.bytes(200, new byte[] {'o', 'k'}, "text/plain");

  private static Application app;

  @BeforeAll
  static void boot() {
    app = Application.configure(Env.of(Map.of()))
        .withMiddleware(m -> m.append((request, next) -> next.handle(request)))
        .withRouting(r -> {
          r.get("/plain", request -> PREBUILT);
          r.get("/users/{user}/posts/{post}", request -> PREBUILT).name("posts.show");
        })
        .build();
  }

  @AfterAll
  static void close() {
    app.close();
  }

  private static long bytesPerRequest(String target) {
    Request request = Request.of(Method.GET, target, HEADERS, new byte[0], null);
    for (int i = 0; i < 60_000; i++) {
      app.handle(request);
    }
    int runs = 50_000;
    long thread = Thread.currentThread().threadId();
    long before = THREADS.getThreadAllocatedBytes(thread);
    for (int i = 0; i < runs; i++) {
      app.handle(request);
    }
    return (THREADS.getThreadAllocatedBytes(thread) - before) / runs;
  }

  @Test
  void aLiteralRouteStaysUnderItsBudget() {
    assertThat(bytesPerRequest("/plain")).as("bytes per request, literal route").isLessThan(450);
  }

  @Test
  void aRouteWithTwoParametersStaysUnderItsBudget() {
    assertThat(bytesPerRequest("/users/42/posts/7"))
        .as("bytes per request, two route parameters")
        .isLessThan(900);
  }
}
