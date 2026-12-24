import type { Migration } from "@tarvajs/database";
import { createJobsTables } from "./migrations/0001_01_01_000000_create_jobs_tables.ts";
// tarva:imports

/** `tarva migrate` runs these in this order. */
export const migrations: readonly Migration[] = [
  createJobsTables,
  // tarva:migrations
];
