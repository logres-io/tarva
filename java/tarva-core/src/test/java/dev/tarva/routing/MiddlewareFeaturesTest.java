package dev.tarva.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.tarva.config.Env;
import dev.tarva.foundation.Application;
import dev.tarva.foundation.Current;
import dev.tarva.foundation.ServiceKey;
import dev.tarva.http.Handler;
import dev.tarva.http.Middleware;
import dev.tarva.http.Request;
import dev.tarva.http.Response;
import dev.tarva.testing.TestClient;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

final class MiddlewareFeaturesTest {

  private static final class AlphaMiddleware implements Middleware {
    private final List<String> log;
    private final String label;

    AlphaMiddleware(List<String> log) {
      this(log, "alpha");
    }

    AlphaMiddleware(List<String> log, String label) {
      this.log = log;
      this.label = label;
    }

    @Override
    public Response handle(Request request, Handler next) throws Exception {
      log.add(label);
      return next.handle(request);
    }
  }

  private static final class BetaMiddleware implements Middleware {
    private final List<String> log;
    private final String label;

    BetaMiddleware(List<String> log) {
      this(log, "beta");
    }

    BetaMiddleware(List<String> log, String label) {
      this.log = log;
      this.label = label;
    }

    @Override
    public Response handle(Request request, Handler next) throws Exception {
      log.add(label);
      return next.handle(request);
    }
  }

  private static final class GammaMiddleware implements Middleware {
    private final List<String> log;

    GammaMiddleware(List<String> log) {
      this.log = log;
    }

    @Override
    public Response handle(Request request, Handler next) throws Exception {
      log.add("gamma");
      return next.handle(request);
    }
  }

  private static final class RecordingTerminable implements Middleware {
    private final List<String> events;
    private final String name;
    private final boolean throwOnTerminate;

    RecordingTerminable(List<String> events, String name) {
      this(events, name, false);
    }

    RecordingTerminable(List<String> events, String name, boolean throwOnTerminate) {
      this.events = events;
      this.name = name;
      this.throwOnTerminate = throwOnTerminate;
    }

    @Override
    public Response handle(Request request, Handler next) throws Exception {
      events.add("before:" + name);
      Response response = next.handle(request);
      events.add("after:" + name);
      return response.withHeader("X-Seen-" + name, "1");
    }

    @Override
    public void terminate(Request request, Response response) throws Exception {
      events.add("terminate:" + name + ":" + response.status());
      if (throwOnTerminate) {
        throw new IOException("terminate boom from " + name);
      }
    }
  }

  private static Middleware tag(List<String> log, String name) {
    return (req, next) -> {
      log.add(name);
      return next.handle(req);
    };
  }

  // ---- Priority / SortedMiddleware semantics -------------------------------------------------

  @Test
  void prioritySortsByAliasWithExactLaravelSortedMiddlewareSemantics() {
    List<String> log = new ArrayList<>();
    MiddlewareRegistry registry = new MiddlewareRegistry()
        .alias("a", tag(log, "a"))
        .alias("b", tag(log, "b"))
        .alias("c", tag(log, "c"))
        .alias("x", tag(log, "x"))
        .alias("y", tag(log, "y"))
        .alias("z", tag(log, "z"))
        .alias("w", tag(log, "w"))
        .priority("a", "b", "c");

    // [x, c, y, a, z, b, w] -> [x, a, b, c, y, z, w]
    List<MiddlewareEntry> entries = List.of(
        MiddlewareEntry.named("x"),
        MiddlewareEntry.named("c"),
        MiddlewareEntry.named("y"),
        MiddlewareEntry.named("a"),
        MiddlewareEntry.named("z"),
        MiddlewareEntry.named("b"),
        MiddlewareEntry.named("w"));

    List<ResolvedMiddleware> resolved =
        registry.resolveWithNames(entries, Set.of(), Set.of(), "GET /test");
    List<String> names = resolved.stream()
        .map(rm -> rm.names().iterator().next())
        .toList();
    assertThat(names).containsExactly("x", "a", "b", "c", "y", "z", "w");

    // [a, x, b] is already in priority order -> x stays between a and b
    List<ResolvedMiddleware> alreadyOrdered = registry.resolveWithNames(
        List.of(
            MiddlewareEntry.named("a"),
            MiddlewareEntry.named("x"),
            MiddlewareEntry.named("b")),
        Set.of(),
        Set.of(),
        "GET /ordered");
    assertThat(alreadyOrdered.stream().map(rm -> rm.names().iterator().next()).toList())
        .containsExactly("a", "x", "b");

    // [x, b, y, z, a] -> [x, a, b, y, z]
    List<ResolvedMiddleware> bubble = registry.resolveWithNames(
        List.of(
            MiddlewareEntry.named("x"),
            MiddlewareEntry.named("b"),
            MiddlewareEntry.named("y"),
            MiddlewareEntry.named("z"),
            MiddlewareEntry.named("a")),
        Set.of(),
        Set.of(),
        "GET /bubble");
    assertThat(bubble.stream().map(rm -> rm.names().iterator().next()).toList())
        .containsExactly("x", "a", "b", "y", "z");
  }

  @Test
  void prioritySortsByClassPreservesEqualPriorityOrderAndMatchesMixedAliasesAndParams() {
    List<String> log = new ArrayList<>();
    try (Application app = Application.configure(Env.of(Map.of()))
        .withMiddleware(m -> {
          assertThat(m.priority(AlphaMiddleware.class, BetaMiddleware.class)).isSameAs(m);
          assertThat(m.appendToPriorityList("throttle")).isSameAs(m);
          assertThat(m.prependToPriorityList(GammaMiddleware.class)).isSameAs(m);
          m.alias("alpha", new AlphaMiddleware(log))
              .alias("beta1", new BetaMiddleware(log, "beta1"))
              .alias("beta2", new BetaMiddleware(log, "beta2"))
              .alias("gamma", new GammaMiddleware(log))
              .alias("unprioritized1", tag(log, "u1"))
              .alias("unprioritized2", tag(log, "u2"))
              .parameterized("throttle", arg -> tag(log, "throttle:" + arg))
              .group("stack", "unprioritized1", "throttle:60,1", "beta1", "beta2");
        })
        .withRouting(r -> r.get("/sorted", req -> {
          log.add("handler");
          return Response.text("ok");
        }).middleware("stack", "unprioritized2", "alpha", "gamma"))
        .build()) {
      TestClient.of(app).get("/sorted").assertOk();
      // Priority list: [Gamma, Alpha, Beta, "throttle"]
      // Input: [u1, throttle:60,1, beta1, beta2, u2, alpha, gamma]
      // Sorted: [u1, gamma, alpha, beta1, beta2, throttle:60,1, u2]
      assertThat(log).containsExactly(
          "u1", "gamma", "alpha", "beta1", "beta2", "throttle:60,1", "u2", "handler");
    }
  }

  @Test
  void prependAndAppendToPriorityListRepositionExistingEntries() {
    List<String> log = new ArrayList<>();
    try (Application app = Application.configure(Env.of(Map.of()))
        .withMiddleware(m -> m
            .alias("a", tag(log, "a"))
            .alias("b", tag(log, "b"))
            .alias("c", tag(log, "c"))
            .priority("a", "b", "c")
            // Move "c" to highest priority, move "a" to lowest priority -> [c, b, a]
            .prependToPriorityList("c")
            .appendToPriorityList("a"))
        .withRouting(r -> r.get("/p", req -> {
          log.add("handler");
          return Response.text("ok");
        }).middleware("a", "b", "c"))
        .build()) {
      TestClient.of(app).get("/p").assertOk();
      assertThat(log).containsExactly("c", "b", "a", "handler");
    }
  }

  // ---- Terminable middleware -----------------------------------------------------------------

  @Test
  void terminableMiddlewareRunsAfterResponseInExecutionOrderWithFinalRequestAndResponse() {
    List<String> events = new ArrayList<>();
    AtomicReference<String> observedRouteParam = new AtomicReference<>();
    AtomicReference<String> observedRequestId = new AtomicReference<>();
    AtomicReference<String> observedService = new AtomicReference<>();
    AtomicReference<String> observedResponseHeader = new AtomicReference<>();
    ServiceKey<String> svcKey = ServiceKey.create("audit");

    Middleware globalTerminable = new Middleware() {
      @Override
      public Response handle(Request request, Handler next) throws Exception {
        events.add("before:global");
        Response response = next.handle(request);
        events.add("after:global");
        return response.withHeader("X-Global", "done");
      }

      @Override
      public void terminate(Request request, Response response) {
        events.add("terminate:global");
        observedRouteParam.set(request.param("id"));
        observedRequestId.set(Current.requestId());
        observedService.set(svcKey.get());
        observedResponseHeader.set(response.header("X-Request-Id"));
      }
    };

    try (Application app = Application.configure(Env.of(Map.of()))
        .withServices(svcKey, ctx -> "audit-svc")
        .withMiddleware(m -> m
            .append(globalTerminable)
            // Lambda middleware still works with @FunctionalInterface
            .append((req, next) -> next.handle(req).withHeader("X-Lambda", "yes"))
            .alias("r1", new RecordingTerminable(events, "r1"))
            .alias("r2", new RecordingTerminable(events, "r2")))
        .withRouting(r -> r.get("/items/{id}", req -> {
          events.add("handler");
          return Response.text("item-" + req.param("id"));
        }).middleware("r1", "r2"))
        .build()) {
      var res = TestClient.of(app).withHeader("X-Request-Id", "req-42").get("/items/99");
      res.assertOk()
          .assertSee("item-99")
          .assertHeader("X-Lambda", "yes")
          .assertHeader("X-Global", "done")
          .assertHeader("X-Request-Id", "req-42");

      assertThat(events).containsExactly(
          "before:global",
          "before:r1",
          "before:r2",
          "handler",
          "after:r2",
          "after:r1",
          "after:global",
          "terminate:global",
          "terminate:r1:200",
          "terminate:r2:200");
      assertThat(observedRouteParam.get()).isEqualTo("99");
      assertThat(observedRequestId.get()).isEqualTo("req-42");
      assertThat(observedService.get()).isEqualTo("audit-svc");
      assertThat(observedResponseHeader.get()).isEqualTo("req-42");
    }
  }

  @Test
  void terminateExceptionIsReportedWithoutBreakingResponseOrSubsequentTerminables() {
    List<String> events = new ArrayList<>();
    List<String> reported = new ArrayList<>();

    try (Application app = Application.configure(Env.of(Map.of()))
        .withExceptions(e -> e.reportable(IOException.class, ex -> reported.add(ex.getMessage())))
        .withMiddleware(m -> m
            .append(new RecordingTerminable(events, "global-boom", true))
            .alias("route-ok", new RecordingTerminable(events, "route-ok")))
        .withRouting(r -> r.get("/ok", req -> {
          events.add("handler");
          return Response.text("still-ok");
        }).middleware("route-ok"))
        .build()) {
      TestClient.of(app).get("/ok").assertOk().assertSee("still-ok");

      assertThat(reported).containsExactly("terminate boom from global-boom");
      assertThat(events).containsExactly(
          "before:global-boom",
          "before:route-ok",
          "handler",
          "after:route-ok",
          "after:global-boom",
          "terminate:global-boom:200",
          "terminate:route-ok:200");
    }
  }

  @Test
  void terminateSkipsShortCircuitedAndBypassedMiddlewareAndRunsOnErrorResponses() {
    List<String> events = new ArrayList<>();
    Middleware shortCircuit = new Middleware() {
      @Override
      public Response handle(Request request, Handler next) {
        events.add("before:gate");
        return Response.status(403);
      }

      @Override
      public void terminate(Request request, Response response) {
        events.add("terminate:gate:" + response.status());
      }
    };

    try (Application app = Application.configure(Env.of(Map.of()))
        .withMiddleware(m -> m
            .append(new RecordingTerminable(events, "global"))
            .alias("gate", shortCircuit)
            .alias("inner", new RecordingTerminable(events, "inner")))
        .withRouting(r -> {
          r.get("/blocked", req -> Response.text("nope")).middleware("gate", "inner");
          r.get("/crash", req -> {
            throw new IllegalStateException("handler crash");
          }).middleware("inner");
        })
        .build()) {
      // Short-circuit: inner neither handles nor terminates; global & gate terminate with 403
      TestClient.of(app).get("/blocked").assertStatus(403);
      assertThat(events).containsExactly(
          "before:global",
          "before:gate",
          "after:global",
          "terminate:global:403",
          "terminate:gate:403");

      // Bypassed middleware does not terminate
      events.clear();
      TestClient.of(app).withoutMiddleware("gate").get("/blocked").assertOk();
      assertThat(events).containsExactly(
          "before:global",
          "before:inner",
          "after:inner",
          "after:global",
          "terminate:global:200",
          "terminate:inner:200");

      // Handler exception: terminate still runs with rendered 500 response
      events.clear();
      TestClient.of(app).get("/crash").assertStatus(500);
      assertThat(events).containsExactly(
          "before:global",
          "before:inner",
          "after:inner",
          "after:global",
          "terminate:global:500",
          "terminate:inner:500");
    }
  }

  // ---- Group & global mutation helpers -------------------------------------------------------

  @Test
  void groupMutationHelpersPrependRemoveAndReplaceInPlace() {
    List<String> log = new ArrayList<>();
    try (Application app = Application.configure(Env.of(Map.of()))
        .withMiddleware(m -> {
          m.alias("a", tag(log, "a"))
              .alias("b", tag(log, "b"))
              .alias("c", tag(log, "c"))
              .alias("d", tag(log, "d"))
              .alias("e", tag(log, "e"))
              .alias("b2", tag(log, "b2"))
              .group("web", "b", "c");

          assertThat(m.prependToGroup("web", "a", "d")).isSameAs(m);
          assertThat(m.appendToGroup("web", "e")).isSameAs(m);
          // Now web = [a, d, b, c, e]
          assertThat(m.removeFromGroup("web", "d", "missing", "d")).isSameAs(m);
          // Now web = [a, b, c, e]
          assertThat(m.replaceInGroup("web", "b", "b2")).isSameAs(m);
          // Now web = [a, b2, c, e]
        })
        .withRouting(r -> r.get("/g", req -> {
          log.add("handler");
          return Response.text("ok");
        }).middleware("web"))
        .build()) {
      TestClient.of(app).get("/g").assertOk();
      assertThat(log).containsExactly("a", "b2", "c", "e", "handler");
    }
  }

  @Test
  void groupMutationHelpersRejectUnknownGroupsAndMissingReplaceTarget() {
    MiddlewareRegistry registry = new MiddlewareRegistry().group("web", "a");

    assertThatThrownBy(() -> registry.prependToGroup("missing", "x"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("'missing'");
    assertThatThrownBy(() -> registry.removeFromGroup("missing", "x"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("'missing'");
    assertThatThrownBy(() -> registry.replaceInGroup("missing", "a", "b"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("'missing'");
    assertThatThrownBy(() -> registry.replaceInGroup("web", "not-there", "b"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("'not-there'");
  }

  @Test
  void removeGlobalMiddlewareByClassAndByInstanceReturnsThis() {
    List<String> log = new ArrayList<>();
    Middleware kept = tag(log, "kept");
    Middleware removedInstance = tag(log, "removed-instance");

    try (Application app = Application.configure(Env.of(Map.of()))
        .withMiddleware(m -> {
          m.append(new AlphaMiddleware(log, "alpha-1"))
              .append(kept)
              .append(removedInstance)
              .append(new AlphaMiddleware(log, "alpha-2"))
              .append(new BetaMiddleware(log, "beta"));

          assertThat(m.remove(AlphaMiddleware.class)).isSameAs(m);
          assertThat(m.remove(removedInstance)).isSameAs(m);
          // Removing absent class/instance is a safe no-op returning this
          assertThat(m.remove(GammaMiddleware.class)).isSameAs(m);
          assertThat(m.remove(removedInstance)).isSameAs(m);
        })
        .withRouting(r -> r.get("/global", req -> {
          log.add("handler");
          return Response.text("ok");
        }))
        .build()) {
      TestClient.of(app).get("/global").assertOk();
      assertThat(log).containsExactly("kept", "beta", "handler");
    }
  }
}
