import { Scheduler } from "@tarvajs/async";
import { ConsoleApplication } from "@tarvajs/console";
import { createApp } from "./app.ts";
import { migrations } from "./database/migrations.ts";
// tarva:imports

/** Runs `tarva <command>`, such as `tarva migrate`. */
async function main(): Promise<number> {
  const app = await createApp();
  const scheduler = new Scheduler();
  // `tarva schedule:work` runs these: scheduler.task("prune", prune).daily();
  const cli = ConsoleApplication.for(app, {
    migrations,
    scheduler,
    seeders: [
      // tarva:seeders
    ],
  });
  // tarva:commands
  try {
    return await cli.run();
  } finally {
    await app.close();
  }
}

void main().then((code) => process.exit(code));
