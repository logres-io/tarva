import { Application, Config, Datastar, Env, TarvaResponse, healthCheck } from "@tarvajs/core";
import { DatabaseQueueDriver, QUEUE_KEY, QueueManager, Tracer } from "@tarvajs/async";
import { DB, DB_KEY, DatabaseManager } from "@tarvajs/database";
import { defaultServer, openDatabase, runtimeInfo } from "@tarvajs/runtime";
import { Kit, TarvaDashboard, UiAssets, html } from "@tarvajs/ui";

/** The console, the tests and the server all start the app here. */
export async function createApp(env: Env = Env.system()): Promise<Application> {
  const db = await openDatabase(new Config(env).require("DATABASE_URL"));
  const queue = new QueueManager(new DatabaseQueueDriver(db));
  // Register every job here, so that `tarva queue:work` can run it: queue.register(sendInvoice);

  const tracer = new Tracer();
  const info = runtimeInfo();
  const dashboard = new TarvaDashboard({
    title: "__APP_NAME__ Dashboard",
    runtimeName: info.runtime === "bun" ? "Bun" : "Node.js",
    healthProbes: { database: async () => void (await db.query("SELECT 1")) },
    tracer,
  });

  return Application.configure(env)
    .withServer(defaultServer())
    .withServices(DB_KEY, (ctx) => {
      ctx.onClose(() => db.close());
      return new DatabaseManager(db);
    })
    .withServices(QUEUE_KEY, () => queue)
    .withMiddleware((m) => {
      m.append(tracer.middleware());
    })
    .withRouting((r) => {
      UiAssets.mount(r);
      dashboard.mount(r);

      r.get("/up", healthCheck({ database: async () => void (await DB.query("SELECT 1")) })).name("health");

      r.get("/", () =>
        Kit.page({
          title: "__APP_NAME__ — Tarva TypeScript",
          body: Kit.appShell({
            brand: "__APP_NAME__",
            subtitle: `${info.runtime} (${info.preferredEngine})`,
            nav: [
              { label: "Home", href: "/", active: true, icon: "home" },
              { label: "Dashboard", href: "/_tarva", icon: "activity" },
            ],
            content: Kit.card({
              title: "Welcome to Tarva TypeScript",
              subtitle: "Datastar 1.0.5 reactive hypermedia + dual-target Bun / Node.js engine",
              body: html`<div id="greeting">Ready on <strong>${info.preferredEngine}</strong>.</div>
                <div style="margin-top:1rem;">
                  ${Kit.button({ label: "Ping via Datastar SSE", datastarOnClick: "@get('/ping-sse')" })}
                </div>`,
            }),
          }),
        }),
      ).name("home");

      r.get("/ping-sse", (req) =>
        Datastar.stream(req, async (sse) => {
          await sse.patchElements('<div id="greeting">Live SSE reply from Tarva TypeScript!</div>');
        }),
      ).name("ping.sse");
    })
    .build();
}
