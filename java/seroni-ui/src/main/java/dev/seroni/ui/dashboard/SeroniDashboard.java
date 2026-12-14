package dev.seroni.ui.dashboard;

import dev.seroni.foundation.Current;
import dev.seroni.http.HealthProbe;
import dev.seroni.http.HttpException;
import dev.seroni.http.Method;
import dev.seroni.http.Request;
import dev.seroni.http.Response;
import dev.seroni.queue.FailedJob;
import dev.seroni.queue.QueueDriver;
import dev.seroni.queue.QueueManager;
import dev.seroni.routing.Route;
import dev.seroni.routing.Router;
import dev.seroni.telemetry.MemorySpanExporter;
import dev.seroni.telemetry.SpanData;
import dev.seroni.ui.UiViews;
import dev.seroni.ui.UiViewsBuilder;
import dev.seroni.ui.kit.Kit;
import dev.seroni.ui.kit.Markup;
import dev.seroni.ui.kit.Props;
import gg.jte.Content;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/// Lightweight operational UI dashboard (Horizon / Pulse / Telescope equivalent) powered by
/// `seroni-ui` JTE components and Datastar 1.0.5 SSE patching — zero JavaScript build step.
///
/// Inspects JVM memory & health probes, compiled routes, failed queue jobs (with live Datastar
/// retry & flush), and recent OpenTelemetry trace spans. Protected by an explicit authorization
/// gate (default-deny).
public final class SeroniDashboard {

  private final String prefix;
  private final Predicate<Request> authorize;
  private final Map<String, HealthProbe> probes;
  private final @Nullable MemorySpanExporter traces;
  private final UiViews views;

  SeroniDashboard(SeroniDashboardBuilder b) {
    this.prefix = b.prefix;
    this.authorize = b.authorize;
    this.probes = Map.copyOf(b.probes);
    this.traces = b.traces;
    UiViewsBuilder vb =
        UiViews.builder(b.assets)
            .titleSuffix(" - Seroni Dashboard")
            .shell(this::shell);
    if (b.plainCookies) {
      vb.plainHttpCookies();
    }
    this.views = vb.build();
  }

  public static SeroniDashboardBuilder builder() {
    return new SeroniDashboardBuilder();
  }

  /// Registers all dashboard routes and `seroni-ui` assets on `router`.
  public void routes(Router router) {
    views.routes(router);
    router.middleware((req, next) -> {
      if (!authorize.test(req)) {
        throw new HttpException(403, "Forbidden");
      }
      return next.handle(req);
    }).group(dash -> {
      dash.get(prefix, this::overview).name("seroni.dashboard");
      dash.get(prefix + "/routes", this::routesPage).name("seroni.dashboard.routes");
      dash.get(prefix + "/queues", this::queuesPage).name("seroni.dashboard.queues");
      dash.post(prefix + "/queues/failed/{uuid}/retry", this::retryFailedJob)
          .name("seroni.dashboard.queues.retry");
      dash.post(prefix + "/queues/failed/flush", this::flushFailedJobs)
          .name("seroni.dashboard.queues.flush");
      dash.get(prefix + "/traces", this::tracesPage).name("seroni.dashboard.traces");
    });
  }

  private Props.AppShell shell(Request req) {
    String path = req.path();
    List<Props.NavItem> items = List.of(
        new Props.NavItem("Overview", prefix, "activity", path.equals(prefix)),
        new Props.NavItem("Routes", prefix + "/routes", "route", path.equals(prefix + "/routes")),
        new Props.NavItem("Queues", prefix + "/queues", "layers", path.startsWith(prefix + "/queues")),
        new Props.NavItem("Traces", prefix + "/traces", "radar", path.equals(prefix + "/traces")));
    return new Props.AppShell(
        prefix,
        List.of(new Props.NavGroup("Operations", items)),
        null,
        0,
        new Props.ShellUser("Operator", "ops", null),
        "Seroni",
        null,
        null,
        null,
        null,
        null,
        new Props.Brand("Seroni Dashboard", null, null, 24));
  }

  private Response overview(Request req) {
    Runtime rt = Runtime.getRuntime();
    long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
    long maxMb = rt.maxMemory() / (1024 * 1024);
    int routeCount = Current.hasApp() ? Current.app().routes().routes().size() : 0;
    int failedCount = failedJobs().size();
    int spanCount = traces == null ? 0 : traces.spans().size();

    Content body = out -> {
      out.writeContent("<h1 class=\"text-2xl font-semibold mb-4\">System Overview</h1>");
      out.writeContent("<div class=\"grid grid-cols-1 md:grid-cols-4 gap-4 mb-6\">");
      statCard("JVM Heap", usedMb + " / " + maxMb + " MB").writeTo(out);
      statCard("Routes", Integer.toString(routeCount)).writeTo(out);
      statCard("Failed Jobs", Integer.toString(failedCount)).writeTo(out);
      statCard("Recorded Spans", Integer.toString(spanCount)).writeTo(out);
      out.writeContent("</div>");

      Kit.card(new Props.Card("Health Probes", null, null, null), cardOut -> {
        if (probes.isEmpty()) {
          cardOut.writeContent("<p class=\"text-sm text-muted-foreground\">No probes registered.</p>");
        } else {
          cardOut.writeContent("<div class=\"space-y-2\">");
          for (Map.Entry<String, HealthProbe> entry : probes.entrySet()) {
            boolean ok = checkProbe(entry.getValue());
            cardOut.writeContent("<div class=\"flex items-center justify-between py-1\"><span>");
            cardOut.writeContent(Markup.escape(entry.getKey()));
            cardOut.writeContent("</span>");
            Kit.badge(
                    new Props.Badge(ok ? "success" : "destructive", null, null, null),
                    Markup.text(ok ? "healthy" : "degraded"))
                .writeTo(cardOut);
            cardOut.writeContent("</div>");
          }
          cardOut.writeContent("</div>");
        }
      }, null).writeTo(out);
    };
    return views.page(req, "Overview", body);
  }

  private Response routesPage(Request req) {
    List<Route> all = Current.hasApp() ? Current.app().routes().routes() : List.of();
    Content body = out -> {
      out.writeContent("<h1 class=\"text-2xl font-semibold mb-4\">Compiled Routes</h1>");
      Kit.card(new Props.Card(null, null, null, null), cardOut -> {
        cardOut.writeContent("<table class=\"w-full text-sm\"><thead><tr class=\"border-b text-left\">");
        cardOut.writeContent("<th class=\"py-2 pr-4\">Methods</th><th class=\"py-2 pr-4\">URI</th><th class=\"py-2 pr-4\">Name</th><th class=\"py-2\">Middleware</th>");
        cardOut.writeContent("</tr></thead><tbody>");
        for (Route r : all) {
          String methods = r.methods().stream().map(Method::name).collect(Collectors.joining(", "));
          cardOut.writeContent("<tr class=\"border-b\"><td class=\"py-2 pr-4 font-mono\">");
          cardOut.writeContent(Markup.escape(methods));
          cardOut.writeContent("</td><td class=\"py-2 pr-4 font-mono\">");
          cardOut.writeContent(Markup.escape(r.uri()));
          cardOut.writeContent("</td><td class=\"py-2 pr-4\">");
          cardOut.writeContent(Markup.escape(r.name() == null ? "—" : r.name()));
          cardOut.writeContent("</td><td class=\"py-2 text-muted-foreground\">");
          cardOut.writeContent(Markup.escape(String.join(", ", r.middleware())));
          cardOut.writeContent("</td></tr>");
        }
        cardOut.writeContent("</tbody></table>");
      }, null).writeTo(out);
    };
    return views.page(req, "Routes", body);
  }

  private Response queuesPage(Request req) {
    return views.page(req, "Queues", failedJobsContent());
  }

  private Response retryFailedJob(Request req) {
    String uuid = req.param("uuid");
    QueueDriver driver = queueDriver();
    boolean retried = driver != null && driver.retryFailed(uuid);
    if (UiViews.isDatastar(req)) {
      return views.stream(req, patches -> {
        patches.page(failedJobsContent());
        patches.flash(
            retried ? "success" : "warn",
            retried ? "Job queued for retry" : "Failed job not found",
            uuid);
      });
    }
    return views.seeOther(req, prefix + "/queues", null);
  }

  private Response flushFailedJobs(Request req) {
    QueueDriver driver = queueDriver();
    long removed = driver == null ? 0 : driver.flushFailed();
    if (UiViews.isDatastar(req)) {
      return views.stream(req, patches -> {
        patches.page(failedJobsContent());
        patches.flash("info", "Flushed failed jobs", removed + " job(s) removed");
      });
    }
    return views.seeOther(req, prefix + "/queues", null);
  }

  private Response tracesPage(Request req) {
    List<SpanData> spans = traces == null ? List.of() : traces.spans();
    Content body = out -> {
      out.writeContent("<h1 class=\"text-2xl font-semibold mb-4\">Recent Traces</h1>");
      Kit.card(new Props.Card(null, null, null, null), cardOut -> {
        if (spans.isEmpty()) {
          cardOut.writeContent("<p class=\"text-sm text-muted-foreground\">No trace spans recorded.</p>");
        } else {
          cardOut.writeContent("<table class=\"w-full text-sm\"><thead><tr class=\"border-b text-left\">");
          cardOut.writeContent("<th class=\"py-2 pr-4\">Trace</th><th class=\"py-2 pr-4\">Span</th><th class=\"py-2 pr-4\">Status</th><th class=\"py-2\">Duration</th>");
          cardOut.writeContent("</tr></thead><tbody>");
          for (SpanData s : spans) {
            long ms = Duration.between(s.startTime(), s.endTime()).toMillis();
            cardOut.writeContent("<tr class=\"border-b\"><td class=\"py-2 pr-4 font-mono\">");
            cardOut.writeContent(Markup.escape(s.traceId()));
            cardOut.writeContent("</td><td class=\"py-2 pr-4\">");
            cardOut.writeContent(Markup.escape(s.name()));
            cardOut.writeContent("</td><td class=\"py-2 pr-4\">");
            Kit.badge(
                    new Props.Badge("ERROR".equals(s.status().name()) ? "destructive" : "success", null, null, null),
                    Markup.text(s.status().name()))
                .writeTo(cardOut);
            cardOut.writeContent("</td><td class=\"py-2 font-mono\">" + ms + " ms</td></tr>");
          }
          cardOut.writeContent("</tbody></table>");
        }
      }, null).writeTo(out);
    };
    return views.page(req, "Traces", body);
  }

  private Content failedJobsContent() {
    List<FailedJob> failed = failedJobs();
    return out -> {
      out.writeContent("<div class=\"flex items-center justify-between mb-4\">");
      out.writeContent("<h1 class=\"text-2xl font-semibold\">Failed Queue Jobs</h1>");
      if (!failed.isEmpty()) {
        Kit.button(
                new Props.Button(
                    "destructive", "sm", "button", null, false, null, null,
                    Map.of("data-on:click", "@post('" + prefix + "/queues/failed/flush')")),
                Markup.text("Flush All"))
            .writeTo(out);
      }
      out.writeContent("</div>");
      Kit.card(new Props.Card(null, null, null, null), cardOut -> {
        if (failed.isEmpty()) {
          cardOut.writeContent("<p class=\"text-sm text-muted-foreground\">No failed jobs.</p>");
        } else {
          cardOut.writeContent("<table class=\"w-full text-sm\"><thead><tr class=\"border-b text-left\">");
          cardOut.writeContent("<th class=\"py-2 pr-4\">UUID</th><th class=\"py-2 pr-4\">Queue</th><th class=\"py-2 pr-4\">Job</th><th class=\"py-2\">Action</th>");
          cardOut.writeContent("</tr></thead><tbody>");
          for (FailedJob job : failed) {
            String retryUrl = prefix + "/queues/failed/" + job.uuid() + "/retry";
            cardOut.writeContent("<tr class=\"border-b\"><td class=\"py-2 pr-4 font-mono\">");
            cardOut.writeContent(Markup.escape(job.uuid()));
            cardOut.writeContent("</td><td class=\"py-2 pr-4\">");
            cardOut.writeContent(Markup.escape(job.queue()));
            cardOut.writeContent("</td><td class=\"py-2 pr-4\">");
            cardOut.writeContent(Markup.escape(job.name()));
            cardOut.writeContent("</td><td class=\"py-2\">");
            Kit.button(
                    new Props.Button(
                        "outline", "sm", "button", null, false, null, null,
                        Map.of("data-on:click", "@post('" + Markup.escape(retryUrl) + "')")),
                    Markup.text("Retry"))
                .writeTo(cardOut);
            cardOut.writeContent("</td></tr>");
          }
          cardOut.writeContent("</tbody></table>");
        }
      }, null).writeTo(out);
    };
  }

  private static Content statCard(String label, String value) {
    return Kit.card(new Props.Card(null, null, null, null), out -> {
      out.writeContent("<div class=\"text-xs uppercase tracking-wide text-muted-foreground\">");
      out.writeContent(Markup.escape(label));
      out.writeContent("</div><div class=\"text-2xl font-semibold mt-1\">");
      out.writeContent(Markup.escape(value));
      out.writeContent("</div>");
    }, null);
  }

  private static boolean checkProbe(HealthProbe probe) {
    try {
      probe.check();
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  private static @Nullable QueueDriver queueDriver() {
    if (!QueueManager.KEY.isBound()) {
      return null;
    }
    return QueueManager.KEY.get().driver();
  }

  private static List<FailedJob> failedJobs() {
    QueueDriver d = queueDriver();
    return d == null ? List.of() : d.failedJobs();
  }
}
