import { DatabaseQueueDriver } from "@tarvajs/async";
import type { Migration } from "@tarvajs/database";

export const createJobsTables: Migration = {
  id: "0001_01_01_000000_create_jobs_tables",
  async up(_schema, db) {
    await new DatabaseQueueDriver(db).ensureTables();
  },
};
