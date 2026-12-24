import { randomBytes } from "node:crypto";
import { Current, HttpException } from "@tarvajs/core";
import { fromSqlTimestamp, Schema, toSqlTimestamp, type Database } from "@tarvajs/database";
import { Hasher } from "./crypto.js";

/**
 * Sealed discriminated union separating B2C Customers, B2B Workforce (Entra/OIDC),
 * and first-class M2M Application Identities (matches Tarva Java's sealed `Principal`).
 */
export type Principal = CustomerPrincipal | WorkforcePrincipal | ApplicationPrincipal;

export interface CustomerPrincipal {
  readonly kind: "customer";
  readonly id: string;
  readonly email: string;
  readonly name?: string;
  readonly scopes: readonly string[];
}

export interface WorkforcePrincipal {
  readonly kind: "workforce";
  readonly id: string;
  readonly email: string;
  readonly tenantId: string;
  readonly issuer: string;
  readonly roles: readonly string[];
  readonly scopes: readonly string[];
}

export interface ApplicationPrincipal {
  readonly kind: "application";
  readonly id: string;
  readonly clientId: string;
  readonly name: string;
  readonly tenantId?: string;
  readonly scopes: readonly string[];
  readonly owner?: string;
}

export interface ApplicationIdentityRecord {
  readonly id: string;
  readonly clientId: string;
  readonly name: string;
  readonly tenantId: string | null;
  readonly owner: string | null;
  readonly scopes: readonly string[];
  readonly primarySecretHash: string;
  readonly secondarySecretHash: string | null;
  readonly secondaryExpiresAt: number | null;
  readonly revokedAt: number | null;
  readonly createdAt: string;
}

export interface ApplicationIdentityStore {
  findByClientId(clientId: string): Promise<ApplicationIdentityRecord | undefined>;
  save(record: ApplicationIdentityRecord): Promise<void>;
}

export class MemoryApplicationIdentityStore implements ApplicationIdentityStore {
  private readonly map = new Map<string, ApplicationIdentityRecord>();

  async findByClientId(clientId: string): Promise<ApplicationIdentityRecord | undefined> {
    const r = this.map.get(clientId);
    return r ? { ...r, scopes: [...r.scopes] } : undefined;
  }

  async save(record: ApplicationIdentityRecord): Promise<void> {
    this.map.set(record.clientId, { ...record, scopes: [...record.scopes] });
  }
}

export class DatabaseApplicationIdentityStore implements ApplicationIdentityStore {
  constructor(
    private readonly db: Database,
    private readonly tableName = "application_identities",
  ) {}

  async ensureTable(): Promise<void> {
    const schema = new Schema(this.db);
    if (await schema.hasTable(this.tableName)) return;
    await schema.create(this.tableName, (t) => {
      t.string("id", 64).primary();
      t.string("client_id", 128).unique();
      t.string("name", 255);
      t.string("tenant_id", 128).nullable();
      t.string("owner", 255).nullable();
      t.text("scopes");
      t.text("primary_secret_hash");
      t.text("secondary_secret_hash").nullable();
      t.bigInteger("secondary_expires_at").nullable();
      t.bigInteger("revoked_at").nullable();
      t.timestamp("created_at");
    });
  }

  async findByClientId(clientId: string): Promise<ApplicationIdentityRecord | undefined> {
    const row = await this.db.table(this.tableName).where("client_id", clientId).first();
    if (!row) return undefined;
    return {
      id: String(row["id"]),
      clientId: String(row["client_id"]),
      name: String(row["name"]),
      tenantId: row["tenant_id"] === null ? null : String(row["tenant_id"]),
      owner: row["owner"] === null ? null : String(row["owner"]),
      scopes: JSON.parse(String(row["scopes"])) as string[],
      primarySecretHash: String(row["primary_secret_hash"]),
      secondarySecretHash:
        row["secondary_secret_hash"] === null ? null : String(row["secondary_secret_hash"]),
      secondaryExpiresAt:
        row["secondary_expires_at"] === null ? null : Number(row["secondary_expires_at"]),
      revokedAt: row["revoked_at"] === null ? null : Number(row["revoked_at"]),
      createdAt: fromSqlTimestamp(row["created_at"]),
    };
  }

  async save(record: ApplicationIdentityRecord): Promise<void> {
    await this.db.table(this.tableName).upsert(
      {
        id: record.id,
        client_id: record.clientId,
        name: record.name,
        tenant_id: record.tenantId,
        owner: record.owner,
        scopes: JSON.stringify(record.scopes),
        primary_secret_hash: record.primarySecretHash,
        secondary_secret_hash: record.secondarySecretHash,
        secondary_expires_at: record.secondaryExpiresAt,
        revoked_at: record.revokedAt,
        created_at: toSqlTimestamp(record.createdAt),
      },
      ["client_id"],
    );
  }
}

/**
 * First-class M2M Application Identity management with dual-secret zero-downtime rotation.
 * Refuses a second rotation while a previous secret is still active so operators explicitly
 * revoke the old secret before rolling again.
 */
export class ApplicationIdentityService {
  constructor(private readonly store: ApplicationIdentityStore) {}

  private now(): Date {
    return Current.hasApp() ? Current.app().clock.now() : new Date();
  }

  async create(opts: {
    name: string;
    scopes: readonly string[];
    tenantId?: string;
    owner?: string;
  }): Promise<{ readonly identity: ApplicationIdentityRecord; readonly clientSecret: string }> {
    const id = `app_${randomBytes(12).toString("hex")}`;
    const clientId = `tarva_app_${randomBytes(12).toString("hex")}`;
    const clientSecret = `tarva_sec_${randomBytes(24).toString("base64url")}`;
    const hash = await Hasher.hash(clientSecret);
    const identity: ApplicationIdentityRecord = {
      id,
      clientId,
      name: opts.name,
      tenantId: opts.tenantId ?? null,
      owner: opts.owner ?? null,
      scopes: [...opts.scopes],
      primarySecretHash: hash,
      secondarySecretHash: null,
      secondaryExpiresAt: null,
      revokedAt: null,
      createdAt: this.now().toISOString(),
    };
    await this.store.save(identity);
    return { identity, clientSecret };
  }

  async rotateSecret(
    clientId: string,
    graceSeconds = 86_400,
  ): Promise<{ readonly identity: ApplicationIdentityRecord; readonly newClientSecret: string }> {
    const existing = await this.store.findByClientId(clientId);
    if (!existing) throw HttpException.notFound(`Application identity "${clientId}" not found.`);
    if (existing.revokedAt !== null) {
      throw new HttpException(409, "Cannot rotate secret for a revoked application identity.");
    }
    const nowSec = Math.floor(this.now().getTime() / 1000);
    if (
      existing.secondarySecretHash !== null &&
      (existing.secondaryExpiresAt === null || existing.secondaryExpiresAt > nowSec)
    ) {
      throw new HttpException(
        409,
        "A previous secret is still active. Revoke the previous secret before rotating again.",
      );
    }
    const newClientSecret = `tarva_sec_${randomBytes(24).toString("base64url")}`;
    const newHash = await Hasher.hash(newClientSecret);
    const updated: ApplicationIdentityRecord = {
      ...existing,
      primarySecretHash: newHash,
      secondarySecretHash: existing.primarySecretHash,
      secondaryExpiresAt: nowSec + graceSeconds,
    };
    await this.store.save(updated);
    return { identity: updated, newClientSecret };
  }

  async revokePreviousSecret(clientId: string): Promise<ApplicationIdentityRecord> {
    const existing = await this.store.findByClientId(clientId);
    if (!existing) throw HttpException.notFound(`Application identity "${clientId}" not found.`);
    const updated: ApplicationIdentityRecord = {
      ...existing,
      secondarySecretHash: null,
      secondaryExpiresAt: null,
    };
    await this.store.save(updated);
    return updated;
  }

  async revoke(clientId: string): Promise<void> {
    const existing = await this.store.findByClientId(clientId);
    if (!existing) throw HttpException.notFound(`Application identity "${clientId}" not found.`);
    await this.store.save({
      ...existing,
      revokedAt: Math.floor(this.now().getTime() / 1000),
    });
  }

  async authenticate(clientId: string, clientSecret: string): Promise<ApplicationPrincipal | undefined> {
    const rec = await this.store.findByClientId(clientId);
    if (!rec || rec.revokedAt !== null) return undefined;
    if (await Hasher.verify(clientSecret, rec.primarySecretHash)) {
      return toApplicationPrincipal(rec);
    }
    const nowSec = Math.floor(this.now().getTime() / 1000);
    if (
      rec.secondarySecretHash &&
      (rec.secondaryExpiresAt === null || rec.secondaryExpiresAt >= nowSec) &&
      (await Hasher.verify(clientSecret, rec.secondarySecretHash))
    ) {
      return toApplicationPrincipal(rec);
    }
    return undefined;
  }
}

function toApplicationPrincipal(rec: ApplicationIdentityRecord): ApplicationPrincipal {
  return {
    kind: "application",
    id: rec.id,
    clientId: rec.clientId,
    name: rec.name,
    tenantId: rec.tenantId ?? undefined,
    scopes: rec.scopes,
    owner: rec.owner ?? undefined,
  };
}

const PRINCIPAL_ATTR = "tarva.principal";

export const Auth = {
  set(principal: Principal | undefined): void {
    Current.setRequestAttribute(PRINCIPAL_ATTR, principal);
  },
  check(): boolean {
    return Current.requestAttribute<Principal>(PRINCIPAL_ATTR) !== undefined;
  },
  principal(): Principal | undefined {
    return Current.requestAttribute<Principal>(PRINCIPAL_ATTR);
  },
  require(): Principal {
    const p = Auth.principal();
    if (!p) throw HttpException.unauthorized("Authentication required.");
    return p;
  },
  requireCustomer(): CustomerPrincipal {
    const p = Auth.require();
    if (p.kind !== "customer") throw HttpException.forbidden("Customer principal required.");
    return p;
  },
  requireWorkforce(): WorkforcePrincipal {
    const p = Auth.require();
    if (p.kind !== "workforce") throw HttpException.forbidden("Workforce principal required.");
    return p;
  },
  requireApplication(): ApplicationPrincipal {
    const p = Auth.require();
    if (p.kind !== "application") throw HttpException.forbidden("Application principal required.");
    return p;
  },
} as const;

export type GateCheck = (principal: Principal, ...args: unknown[]) => boolean | Promise<boolean>;

export type GateBeforeCheck = (
  principal: Principal,
  ability: string,
  ...args: unknown[]
) => boolean | undefined | void | Promise<boolean | undefined | void>;

export type GateAfterCheck = (
  principal: Principal,
  ability: string,
  result: boolean,
  ...args: unknown[]
) => boolean | undefined | void | Promise<boolean | undefined | void>;

export class Gate {
  private readonly abilities = new Map<string, GateCheck>();
  private readonly beforeChecks: GateBeforeCheck[] = [];
  private readonly afterChecks: GateAfterCheck[] = [];

  before(fn: GateBeforeCheck): this {
    this.beforeChecks.push(fn);
    return this;
  }

  after(fn: GateAfterCheck): this {
    this.afterChecks.push(fn);
    return this;
  }

  define(ability: string, check: GateCheck): this {
    this.abilities.set(ability, check);
    return this;
  }

  async allows(ability: string, ...args: unknown[]): Promise<boolean> {
    const principal = Auth.principal();
    if (!principal) return false;

    let result: boolean | undefined;
    for (const before of this.beforeChecks) {
      const override = await before(principal, ability, ...args);
      if (typeof override === "boolean") {
        result = override;
        break;
      }
    }

    if (result === undefined) {
      const fn = this.abilities.get(ability);
      result = fn ? Boolean(await fn(principal, ...args)) : false;
    }

    for (const after of this.afterChecks) {
      const override = await after(principal, ability, result, ...args);
      if (typeof override === "boolean") {
        result = override;
      }
    }

    return result;
  }

  async denies(ability: string, ...args: unknown[]): Promise<boolean> {
    return !(await this.allows(ability, ...args));
  }

  async cannot(ability: string, ...args: unknown[]): Promise<boolean> {
    return this.denies(ability, ...args);
  }

  async any(abilities: readonly string[], ...args: unknown[]): Promise<boolean> {
    for (const ability of abilities) {
      if (await this.allows(ability, ...args)) return true;
    }
    return false;
  }

  async none(abilities: readonly string[], ...args: unknown[]): Promise<boolean> {
    return !(await this.any(abilities, ...args));
  }

  async authorize(ability: string, ...args: unknown[]): Promise<void> {
    if (!(await this.allows(ability, ...args))) {
      throw HttpException.forbidden(`Not authorized for ability "${ability}".`);
    }
  }
}
