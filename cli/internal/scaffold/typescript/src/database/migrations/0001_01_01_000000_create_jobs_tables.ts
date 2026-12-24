import { DatabaseQueueDriver } from "@tarva/async";
import type { Migration } from "@tarva/database";

export const createJobsTables: Migration = {
  id: "0001_01_01_000000_create_jobs_tables",
  async up(_schema, db) {
    await new DatabaseQueueDriver(db).ensureTables();
  },
};
