import {
  Application,
  Current,
  Env,
  HttpException,
  SeroniResponse,
  ValidationException,
} from "@seroni/core";
import {
  DB,
  DB_KEY,
  DatabaseManager,
  defineModel,
  type Database,
  type SqlRow,
} from "@seroni/database";
import { defaultServer, openDatabase } from "@seroni/runtime";

interface User {
  [key: string]: unknown;
  readonly id: number;
  readonly name: string;
  readonly email: string;
  readonly created_at: string;
  readonly updated_at: string;
}

interface Post {
  [key: string]: unknown;
  readonly id: number;
  readonly user_id: number;
  readonly title: string;
  readonly body: string;
  readonly published_at: string | null;
  readonly last_commented_at: string | null;
  readonly created_at: string;
  readonly updated_at: string;
}

interface Comment {
  [key: string]: unknown;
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
  return String(v);
}

function hydrateUser(r: SqlRow): User {
  return {
    id: Number(r["id"]),
    name: String(r["name"]),
    email: String(r["email"]),
    created_at: asIso(r["created_at"]) ?? "",
    updated_at: asIso(r["updated_at"]) ?? "",
  };
}

function hydratePost(r: SqlRow): Post {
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

function hydrateComment(r: SqlRow): Comment {
  return {
    id: Number(r["id"]),
    post_id: Number(r["post_id"]),
    user_id: Number(r["user_id"]),
    body: String(r["body"]),
    created_at: asIso(r["created_at"]) ?? "",
    updated_at: asIso(r["updated_at"]) ?? "",
  };
}

const Users = defineModel<User>({
  table: "users",
  hydrate: hydrateUser,
});

const Posts = defineModel<Post>({
  table: "posts",
  hydrate: hydratePost,
  relations: {
    user: { kind: "belongsTo", target: () => Users, foreignKey: "user_id" },
  },
});

const Comments = defineModel<Comment>({
  table: "comments",
  hydrate: hydrateComment,
});

function parsePositiveId(raw: string | undefined): number {
  if (!raw || !/^\d+$/.test(raw)) {
    throw HttpException.notFound("Resource not found.");
  }
  const id = Number(raw);
  if (!Number.isSafeInteger(id) || id <= 0) {
    throw HttpException.notFound("Resource not found.");
  }
  return id;
}

export async function createBenchApp(env: Env = Env.system()): Promise<{
  app: Application;
  db: Database;
}> {
  const dbUrl = env.get("DATABASE_URL") ?? "postgres://postgres@127.0.0.1:55432/bench_seroni_ts";
  const db = await openDatabase(dbUrl);
  const manager = new DatabaseManager(db);

  const app = Application.configure(env)
    .withServer(defaultServer())
    .withServices(DB_KEY, (ctx) => {
      ctx.onClose(() => manager.close());
      return manager;
    })
    .withRouting((router) => {
      router.prefix("/api").group((api) => {
        api.get("/text", () => SeroniResponse.text("Hello World")).name("api.text");

        api.get("/json", () => SeroniResponse.json({ message: "Hello World" })).name("api.json");

        api
          .get("/echo/{name}/{number}", (req) =>
            SeroniResponse.text(`name=${req.param("name")} number=${req.param("number")}`),
          )
          .whereNumber("number")
          .name("api.echo");

        api
          .get("/posts", async (req) => {
            const pageNum = Math.max(1, Number.parseInt(req.query("page") ?? "1", 10) || 1);
            const perPage = 15;
            const page = await Posts.query()
              .whereNotNull("published_at")
              .orderBy("published_at", "desc")
              .paginate(pageNum, perPage);

            const hydrated = page.data.map(hydratePost);
            const withUsers = await Posts.load(hydrated, ["user"]);

            // Single GROUP BY query for comments_count across the 15 page rows (no N+1!)
            const ids = hydrated.map((p) => p.id);
            const counts = new Map<number, number>();
            if (ids.length > 0) {
              const placeholders = ids.map(() => "?").join(", ");
              const rows = await DB.query(
                `SELECT "post_id", COUNT(*) AS "cnt" FROM "comments" WHERE "post_id" IN (${placeholders}) GROUP BY "post_id"`,
                ids,
              );
              for (const row of rows) {
                counts.set(Number(row["post_id"]), Number(row["cnt"]));
              }
            }

            const data = withUsers.map((row) => {
              const rawUser = row["user"] as SqlRow | null;
              return {
                id: row.id,
                user_id: row.user_id,
                title: row.title,
                body: row.body,
                published_at: row.published_at,
                last_commented_at: row.last_commented_at,
                created_at: row.created_at,
                updated_at: row.updated_at,
                user: rawUser ? hydrateUser(rawUser) : null,
                comments_count: counts.get(row.id) ?? 0,
              };
            });

            return SeroniResponse.json({
              data,
              current_page: page.page,
              per_page: page.perPage,
              total: page.total,
              last_page: page.lastPage,
              from: page.from,
              to: page.to,
            });
          })
          .name("api.posts.index");

        api
          .get("/posts/{post}", async (req) => {
            const id = parsePositiveId(req.param("post"));
            const post = await Posts.findOrFail(id);
            return SeroniResponse.json(post);
          })
          .name("api.posts.show");

        api
          .post("/posts/{post}/comments", async (req) => {
            const postId = parsePositiveId(req.param("post"));
            const post = await Posts.findOrFail(postId);

            const payload = req.json<Record<string, unknown>>();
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
              const exists = await Users.query().where("id", userId).exists();
              if (!exists) {
                errors["user_id"] = ["The selected user_id is invalid."];
              }
            }

            if (Object.keys(errors).length > 0) {
              throw new ValidationException(errors);
            }

            const now = Current.app().clock.now().toISOString();
            const created = await DB.transaction(async () => {
              const comment = await Comments.create({
                post_id: post.id,
                user_id: userId,
                body: bodyText,
                created_at: now,
                updated_at: now,
              });
              await DB.table("posts")
                .where("id", post.id)
                .update({ last_commented_at: now, updated_at: now });
              return comment;
            });

            return SeroniResponse.json(created, 201);
          })
          .name("api.comments.store");
      });
    })
    .build();

  return { app, db };
}
