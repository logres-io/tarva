import {
  HealthRegistry,
  MemoryMetrics,
  err,
  ok,
  serviceError,
  type Result,
} from "@seroni/core";
import { createDbHandle, withTransaction, type SqlRow, type Tx } from "@seroni/db";
import {
  compileApp,
  healthRoutes,
  json,
  metricsRoutes,
  route,
  scope,
  text,
} from "@seroni/http";
import {
  RUNTIME_NAME,
  createSqlClient,
  parseWorkerSpec,
  serveCluster,
} from "@seroni/runtime";

interface UserDto {
  readonly id: number;
  readonly name: string;
  readonly email: string;
  readonly created_at: string;
  readonly updated_at: string;
}

interface PostDto {
  readonly id: number;
  readonly user_id: number;
  readonly title: string;
  readonly body: string;
  readonly published_at: string | null;
  readonly last_commented_at: string | null;
  readonly created_at: string;
  readonly updated_at: string;
}

interface PostListItemDto extends PostDto {
  readonly user: UserDto | null;
  readonly comments_count: number;
}

interface CommentDto {
  readonly id: number;
  readonly post_id: number;
  readonly user_id: number;
  readonly body: string;
  readonly created_at: string;
  readonly updated_at: string;
}

function asIso(v: unknown): string | null {
  if (v === null || v === undefined) return null;
  if (v instanceof Date) return v.toISOString();
  const s = String(v);
  // Normalize PG text timestamp "2026-01-01 12:00:00+00" or "2026-01-01 12:00:00" to ISO-8601
  if (s.includes("T")) return s;
  return s.replace(" ", "T") + (s.endsWith("Z") || /[+-]\d{2}(:?\d{2})?$/.test(s) ? "" : "Z");
}

function mapUser(r: SqlRow): UserDto {
  return {
    id: Number(r["id"]),
    name: String(r["name"]),
    email: String(r["email"]),
    created_at: asIso(r["created_at"]) ?? "",
    updated_at: asIso(r["updated_at"]) ?? "",
  };
}

function mapPost(r: SqlRow): PostDto {
  return {
    id: Number(r["id"]),
    user_id: Number(r["user_id"]),
    title: String(r["title"]),
    body: String(r["body"]),
    published_at: asIso(r["published_at"]),
    last_commented_at: asIso(r["last_commented_at"]),
    created_at: asIso(r["created_at"]) ?? "",
    updated_at: asIso(r["updated_at"]) ?? "",
  };
}

function mapComment(r: SqlRow): CommentDto {
  return {
    id: Number(r["id"]),
    post_id: Number(r["post_id"]),
    user_id: Number(r["user_id"]),
    body: String(r["body"]),
    created_at: asIso(r["created_at"]) ?? "",
    updated_at: asIso(r["updated_at"]) ?? "",
  };
}

function parsePositiveId(raw: string | undefined): number | null {
  if (!raw || !/^\d+$/.test(raw)) return null;
  const n = Number(raw);
  return Number.isSafeInteger(n) && n > 0 ? n : null;
}

function buildInPlaceholders(start: number, count: number): string {
  const parts: string[] = [];
  for (let i = 0; i < count; i++) {
    parts.push(`$${start + i}`);
  }
  return parts.join(", ");
}

async function main(): Promise<void> {
  const host = process.env["HTTP_HOST"] ?? "0.0.0.0";
  const port = Number.parseInt(process.env["HTTP_PORT"] ?? "8119", 10);
  const dbUrl =
    process.env["DATABASE_URL"] ??
    "postgres://postgres@127.0.0.1:55432/bench_seroni_ts";
  const poolMax = Number.parseInt(process.env["DB_MAX_CONNECTIONS"] ?? "16", 10);
  const workers = parseWorkerSpec(process.env["HTTP_WORKERS"], 1);

  const clusterRes = await serveCluster({
    workers,
    drainTimeoutMs: 5000,
    listen: { host, port },
    onListen(server, ctx) {
      if (process.env["APP_LOG_LEVEL"] === "info") {
        const suffix = ctx.isClustered ? ` [worker ${ctx.workerId}/${ctx.workerCount}]` : "";
        console.log(
          `seroni-ts-bench (${RUNTIME_NAME} / ${server.engine})${suffix} listening on ${server.url}`,
        );
      }
    },
    async createHandler(ctx) {
      const workerPoolMax = ctx.splitPoolSize(poolMax);
      const sqlClient = await createSqlClient({
        url: dbUrl,
        maxConnections: workerPoolMax,
      });
      const db = createDbHandle("main", sqlClient);
      const ping = await sqlClient.ping();
      if (!ping.ok) {
        await sqlClient.close();
        throw new Error(`db ping failed: ${ping.error.message}`);
      }

      const health = new HealthRegistry();
      health.add("db:main", "critical", async () => {
        const res = await sqlClient.ping();
        return res.ok ? { status: "up" } : { status: "down", reason: res.error.message };
      });
      const metrics = new MemoryMetrics();

      const apiRoutes = scope({ prefix: "/api", module: "bench", auth: "public" }, [
    route({
      method: "GET",
      path: "/text",
      handler: () => text(200, "Hello World"),
    }),

    route({
      method: "GET",
      path: "/json",
      handler: () => json(200, { message: "Hello World" }),
    }),

    route({
      method: "GET",
      path: "/echo/:name/:number",
      handler: (_req, c) => {
        const name = c.params["name"] ?? "";
        const num = c.params["number"] ?? "";
        if (!num || !/^\d+$/.test(num)) {
          return err(serviceError(404, "NOT_FOUND", "not found"));
        }
        return text(200, `name=${name} number=${num}`);
      },
    }),

    route({
      method: "GET",
      path: "/posts",
      handler: async (_req, c) => {
        const rawPage = Number.parseInt(c.query["page"] ?? "1", 10);
        const page = Number.isFinite(rawPage) && rawPage > 0 ? rawPage : 1;
        const perPage = 15;
        const offset = (page - 1) * perPage;

        const countRes = await db.query(
          "SELECT COUNT(*) AS cnt FROM posts WHERE published_at IS NOT NULL",
        );
        if (!countRes.ok) {
          return err(serviceError(500, "INTERNAL", "database error"));
        }
        const total = Number(countRes.value.rows[0]?.["cnt"] ?? 0);

        const postsRes = await db.query(
          "SELECT id, user_id, title, body, published_at, last_commented_at, created_at, updated_at FROM posts WHERE published_at IS NOT NULL ORDER BY published_at DESC LIMIT $1 OFFSET $2",
          [perPage, offset],
        );
        if (!postsRes.ok) {
          return err(serviceError(500, "INTERNAL", "database error"));
        }

        const posts = postsRes.value.rows.map(mapPost);
        const postIds: number[] = [];
        const userIdSet = new Set<number>();
        for (const p of posts) {
          postIds.push(p.id);
          userIdSet.add(p.user_id);
        }

        const usersById = new Map<number, UserDto>();
        const countsByPostId = new Map<number, number>();

        if (posts.length > 0) {
          const userIds = Array.from(userIdSet);
          const uPlaceholders = buildInPlaceholders(1, userIds.length);
          const uRes = await db.query(
            `SELECT id, name, email, created_at, updated_at FROM users WHERE id IN (${uPlaceholders})`,
            userIds,
          );
          if (!uRes.ok) {
            return err(serviceError(500, "INTERNAL", "database error"));
          }
          for (const row of uRes.value.rows) {
            const u = mapUser(row);
            usersById.set(u.id, u);
          }

          const pPlaceholders = buildInPlaceholders(1, postIds.length);
          const cRes = await db.query(
            `SELECT post_id, COUNT(*) AS cnt FROM comments WHERE post_id IN (${pPlaceholders}) GROUP BY post_id`,
            postIds,
          );
          if (!cRes.ok) {
            return err(serviceError(500, "INTERNAL", "database error"));
          }
          for (const row of cRes.value.rows) {
            countsByPostId.set(Number(row["post_id"]), Number(row["cnt"]));
          }
        }

        const data: PostListItemDto[] = posts.map((p: PostDto) => ({
          ...p,
          user: usersById.get(p.user_id) ?? null,
          comments_count: countsByPostId.get(p.id) ?? 0,
        }));

        const lastPage = Math.max(1, Math.ceil(total / perPage));
        const from = data.length === 0 ? null : offset + 1;
        const to = data.length === 0 ? null : offset + data.length;

        return json(200, {
          data,
          current_page: page,
          per_page: perPage,
          total,
          last_page: lastPage,
          from,
          to,
        });
      },
    }),

    route({
      method: "GET",
      path: "/posts/:post",
      handler: async (_req, c) => {
        const id = parsePositiveId(c.params["post"]);
        if (id === null) {
          return err(serviceError(404, "NOT_FOUND", "Post not found."));
        }
        const res = await db.query(
          "SELECT id, user_id, title, body, published_at, last_commented_at, created_at, updated_at FROM posts WHERE id = $1",
          [id],
        );
        if (!res.ok) {
          return err(serviceError(500, "INTERNAL", "database error"));
        }
        const row = res.value.rows[0];
        if (!row) {
          return err(serviceError(404, "NOT_FOUND", "Post not found."));
        }
        return json(200, mapPost(row));
      },
    }),

    route({
      method: "POST",
      path: "/posts/:post/comments",
      handler: async (req, c) => {
        const postId = parsePositiveId(c.params["post"]);
        if (postId === null) {
          return err(serviceError(404, "NOT_FOUND", "Post not found."));
        }

        const postExists = await db.query(
          "SELECT EXISTS(SELECT 1 FROM posts WHERE id = $1) AS ok",
          [postId],
        );
        if (!postExists.ok) {
          return err(serviceError(500, "INTERNAL", "database error"));
        }
        if (!postExists.value.rows[0]?.["ok"]) {
          return err(serviceError(404, "NOT_FOUND", "Post not found."));
        }

        let payload: Record<string, unknown>;
        try {
          const parsed: unknown = await req.json();
          if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
            return json(422, {
              message: "The given data was invalid.",
              errors: { body: ["The body field is required."] },
            });
          }
          payload = parsed as Record<string, unknown>;
        } catch {
          return json(422, {
            message: "The given data was invalid.",
            errors: { body: ["The body field is required."] },
          });
        }

        const errors: Record<string, string[]> = {};
        const rawBody = payload["body"];
        const bodyText = typeof rawBody === "string" ? rawBody.trim() : "";
        if (!bodyText) {
          errors["body"] = ["The body field is required."];
        }

        const rawUserId = payload["user_id"];
        const userId =
          typeof rawUserId === "number"
            ? rawUserId
            : typeof rawUserId === "string" && /^\d+$/.test(rawUserId)
              ? Number(rawUserId)
              : NaN;
        if (!Number.isSafeInteger(userId) || userId <= 0) {
          errors["user_id"] = ["The user_id field is required."];
        } else {
          const userExists = await db.query(
            "SELECT EXISTS(SELECT 1 FROM users WHERE id = $1) AS ok",
            [userId],
          );
          if (!userExists.ok) {
            return err(serviceError(500, "INTERNAL", "database error"));
          }
          if (!userExists.value.rows[0]?.["ok"]) {
            errors["user_id"] = ["The selected user_id is invalid."];
          }
        }

        if (Object.keys(errors).length > 0) {
          return json(422, {
            message: "The given data was invalid.",
            errors,
          });
        }

        const now = new Date().toISOString();
        const txRes: Result<CommentDto, { readonly message: string }> = await withTransaction(
          db,
          async (tx: Tx) => {
            const ins = await tx.query(
              "INSERT INTO comments (post_id, user_id, body, created_at, updated_at) VALUES ($1, $2, $3, $4, $5) RETURNING id, post_id, user_id, body, created_at, updated_at",
              [postId, userId, bodyText, now, now],
            );
            if (!ins.ok) return err({ message: ins.error.message });
            const row = ins.value.rows[0];
            if (!row) return err({ message: "insert returned no row" });

            const upd = await tx.execute(
              "UPDATE posts SET last_commented_at = $1, updated_at = $1 WHERE id = $2",
              [now, postId],
            );
            if (!upd.ok) return err({ message: upd.error.message });

            return ok(mapComment(row));
          },
          (dbErr) => ({ message: dbErr.message }),
        );

        if (!txRes.ok) {
          return err(serviceError(500, "INTERNAL", "database transaction failed"));
        }

        return json(201, txRes.value);
      },
    }),
  ]);

      let isDrainingFn = () => false;
      const compiled = compileApp({
        routes: [
          ...healthRoutes({ health, isDraining: () => isDrainingFn() }),
          ...metricsRoutes({ metrics }),
          ...apiRoutes,
        ],
        metrics,
      });
      if (!compiled.ok) {
        await sqlClient.close();
        throw new Error(
          `failed to compile app: ${compiled.error.problems.map((p) => p.message).join("; ")}`,
        );
      }
      isDrainingFn = () => compiled.value.isDraining();

      return {
        handler: compiled.value.handler,
        beginDrain: () => compiled.value.beginDrain(),
        close: () => sqlClient.close(),
      };
    },
  });

  if (!clusterRes.ok) {
    console.error("seroni-ts-bench: startup failed:", clusterRes.error.problems);
    process.exit(1);
  }
}

void main();
