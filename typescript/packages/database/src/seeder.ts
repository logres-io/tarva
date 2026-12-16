import { DB, type Database } from "./database.js";

export type SeederInput = Seeder | SeederConstructor;

export interface SeederContext {
  readonly db: Database;
  call(seeder: SeederInput | readonly SeederInput[]): Promise<void>;
  callOnce(seeder: SeederInput): Promise<void>;
}

export abstract class Seeder {
  readonly name?: string;
  abstract run(ctx: SeederContext): Promise<void> | void;
}

export type SeederConstructor = new () => Seeder;

export function defineSeeder(
  name: string,
  run: (ctx: SeederContext) => Promise<void> | void,
): Seeder {
  return { name, run };
}

function instantiate(input: SeederInput): { key: unknown; label: string; instance: Seeder } {
  if (typeof input === "function") {
    const instance = new input();
    const label = instance.name ?? input.name ?? "AnonymousSeeder";
    return { key: input, label, instance };
  }
  const label = input.name ?? input.constructor?.name ?? "InlineSeeder";
  return { key: input, label, instance: input };
}

/**
 * Laravel-style database seeder runner supporting nested `ctx.call(...)`,
 * idempotent `ctx.callOnce(...)`, and transactional seeding.
 */
export class DatabaseSeeders {
  private readonly seeders: SeederInput[] = [];

  constructor(...initial: SeederInput[]) {
    this.seeders.push(...initial);
  }

  add(...seeders: SeederInput[]): this {
    this.seeders.push(...seeders);
    return this;
  }

  register(...seeders: SeederInput[]): this {
    return this.add(...seeders);
  }

  async run(db?: Database): Promise<readonly string[]> {
    return DatabaseSeeders.call(db ?? DB.current(), ...this.seeders);
  }

  async runInTransaction(db?: Database): Promise<readonly string[]> {
    const database = db ?? DB.current();
    return database.transaction(() => DatabaseSeeders.call(database, ...this.seeders));
  }

  static async call(db: Database, ...seeders: SeederInput[]): Promise<readonly string[]> {
    const executedLabels: string[] = [];
    const seenOnce = new Set<unknown>();

    const runOne = async (input: SeederInput, once: boolean): Promise<void> => {
      const { key, label, instance } = instantiate(input);
      if (once && seenOnce.has(key)) {
        return;
      }
      seenOnce.add(key);
      executedLabels.push(label);
      await instance.run(ctx);
    };

    const ctx: SeederContext = {
      db,
      async call(target: SeederInput | readonly SeederInput[]): Promise<void> {
        const list = Array.isArray(target) ? target : [target];
        for (const item of list) {
          await runOne(item, false);
        }
      },
      async callOnce(target: SeederInput): Promise<void> {
        await runOne(target, true);
      },
    };

    for (const seeder of seeders) {
      await runOne(seeder, false);
    }
    return executedLabels;
  }
}
