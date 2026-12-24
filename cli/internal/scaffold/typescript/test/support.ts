import { Env, type Application } from "@tarvajs/core";
import { DB, Migrator } from "@tarvajs/database";
import { createApp } from "../src/app.ts";
import { migrations } from "../src/database/migrations.ts";

/** The app with a new, migrated database in memory. Close it when the test is done. */
export async function testApp(): Promise<Application> {
  const app = await createApp(Env.of({ APP_ENV: "testing", DATABASE_URL: "sqlite::memory:" }));
  await app.call(() => new Migrator(DB.current(), migrations).migrate());
  return app;
}
