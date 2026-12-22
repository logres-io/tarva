use std::collections::HashMap;
use std::env;
use std::net::SocketAddr;
use std::process::ExitCode;
use std::sync::Arc;

use http::StatusCode;
use jiff::Timestamp;
use serde::{Deserialize, Serialize};
use sqlx::{PgPool, Row};
use seroni_core::{AppBuilder, AppName, Boot, StartupError, launch};
use seroni_db::{DatabaseModule, Databases, PgTimestamp};
use seroni_http::{
    DispatcherConfig, HttpError, Request, Router, bytes_response, json_response,
};
use tokio::net::TcpListener;

#[derive(Serialize)]
struct UserDto {
    id: i64,
    name: String,
    email: String,
    created_at: String,
    updated_at: String,
}

#[derive(Serialize)]
struct PostDto {
    id: i64,
    user_id: i64,
    title: String,
    body: String,
    published_at: Option<String>,
    last_commented_at: Option<String>,
    created_at: String,
    updated_at: String,
}

#[derive(Serialize)]
struct PostListItemDto {
    id: i64,
    user_id: i64,
    title: String,
    body: String,
    published_at: Option<String>,
    last_commented_at: Option<String>,
    created_at: String,
    updated_at: String,
    user: Option<Arc<UserDto>>,
    comments_count: i64,
}

#[derive(Serialize)]
struct PaginatedPostsDto {
    data: Vec<PostListItemDto>,
    current_page: i64,
    per_page: i64,
    total: i64,
    last_page: i64,
    from: Option<i64>,
    to: Option<i64>,
}

#[derive(Serialize)]
struct CommentDto {
    id: i64,
    post_id: i64,
    user_id: i64,
    body: String,
    created_at: String,
    updated_at: String,
}

#[derive(Deserialize)]
struct StoreCommentReq {
    #[serde(default)]
    body: String,
    #[serde(default)]
    user_id: i64,
}

#[derive(Serialize)]
struct ValidationEnvelope {
    message: &'static str,
    errors: HashMap<&'static str, Vec<&'static str>>,
}

#[derive(Serialize)]
struct MessageDto {
    message: &'static str,
}

fn fmt_ts(ts: PgTimestamp) -> String {
    format!("{}Z", ts.0)
}

fn fmt_opt_ts(ts: Option<PgTimestamp>) -> Option<String> {
    ts.map(fmt_ts)
}

fn build_router(pool: PgPool) -> Router {
    let mut router = Router::new();

    router.get(
        "/api/text",
        Arc::new(|_req: Request| {
            Box::pin(async {
                bytes_response(StatusCode::OK, "text/plain; charset=utf-8", b"Hello World".to_vec())
            })
        }),
    );

    router.get(
        "/api/json",
        Arc::new(|_req: Request| {
            Box::pin(async {
                json_response(StatusCode::OK, &MessageDto { message: "Hello World" })
            })
        }),
    );

    router.get(
        "/api/echo/{name}/{number}",
        Arc::new(|req: Request| {
            Box::pin(async move {
                let name = req.path_param("name").unwrap_or("");
                let number = req.path_param("number").unwrap_or("");
                if number.is_empty() || !number.bytes().all(|b| b.is_ascii_digit()) {
                    return Err(HttpError::not_found("not found"));
                }
                let out = format!("name={name} number={number}");
                bytes_response(StatusCode::OK, "text/plain; charset=utf-8", out.into_bytes())
            })
        }),
    );

    let posts_pool = pool.clone();
    router.get(
        "/api/posts",
        Arc::new(move |req: Request| {
            let pool = posts_pool.clone();
            Box::pin(async move {
                let page = req
                    .query_param("page")
                    .and_then(|v| v.parse::<i64>().ok())
                    .filter(|&n| n > 0)
                    .unwrap_or(1);
                let per_page: i64 = 15;
                let offset = (page - 1) * per_page;

                let mut conn = pool.acquire().await.map_err(|_| HttpError::internal())?;

                let total: i64 = sqlx::query_scalar(
                    "SELECT COUNT(*) FROM posts WHERE published_at IS NOT NULL",
                )
                .fetch_one(&mut *conn)
                .await
                .map_err(|_| HttpError::internal())?;

                let rows = sqlx::query(
                    "SELECT id, user_id, title, body, published_at, last_commented_at, created_at, updated_at \
                     FROM posts WHERE published_at IS NOT NULL ORDER BY published_at DESC LIMIT $1 OFFSET $2",
                )
                .bind(per_page)
                .bind(offset)
                .fetch_all(&mut *conn)
                .await
                .map_err(|_| HttpError::internal())?;

                let mut items = Vec::with_capacity(rows.len());
                let mut post_ids = Vec::with_capacity(rows.len());
                let mut user_ids = Vec::with_capacity(rows.len());

                for r in rows {
                    let id: i64 = r.try_get("id").map_err(|_| HttpError::internal())?;
                    let user_id: i64 = r.try_get("user_id").map_err(|_| HttpError::internal())?;
                    let title: String = r.try_get("title").map_err(|_| HttpError::internal())?;
                    let body: String = r.try_get("body").map_err(|_| HttpError::internal())?;
                    let published_at: Option<PgTimestamp> =
                        r.try_get("published_at").map_err(|_| HttpError::internal())?;
                    let last_commented_at: Option<PgTimestamp> =
                        r.try_get("last_commented_at").map_err(|_| HttpError::internal())?;
                    let created_at: PgTimestamp =
                        r.try_get("created_at").map_err(|_| HttpError::internal())?;
                    let updated_at: PgTimestamp =
                        r.try_get("updated_at").map_err(|_| HttpError::internal())?;

                    post_ids.push(id);
                    if !user_ids.contains(&user_id) {
                        user_ids.push(user_id);
                    }
                    items.push(PostListItemDto {
                        id,
                        user_id,
                        title,
                        body,
                        published_at: fmt_opt_ts(published_at),
                        last_commented_at: fmt_opt_ts(last_commented_at),
                        created_at: fmt_ts(created_at),
                        updated_at: fmt_ts(updated_at),
                        user: None,
                        comments_count: 0,
                    });
                }

                if !items.is_empty() {
                    let u_rows = sqlx::query(
                        "SELECT id, name, email, created_at, updated_at FROM users WHERE id = ANY($1)",
                    )
                    .bind(&user_ids)
                    .fetch_all(&mut *conn)
                    .await
                    .map_err(|_| HttpError::internal())?;

                    let mut users_by_id: HashMap<i64, Arc<UserDto>> =
                        HashMap::with_capacity(u_rows.len());
                    for r in u_rows {
                        let id: i64 = r.try_get("id").map_err(|_| HttpError::internal())?;
                        let u = Arc::new(UserDto {
                            id,
                            name: r.try_get("name").map_err(|_| HttpError::internal())?,
                            email: r.try_get("email").map_err(|_| HttpError::internal())?,
                            created_at: fmt_ts(
                                r.try_get("created_at").map_err(|_| HttpError::internal())?,
                            ),
                            updated_at: fmt_ts(
                                r.try_get("updated_at").map_err(|_| HttpError::internal())?,
                            ),
                        });
                        users_by_id.insert(id, u);
                    }

                    let c_rows = sqlx::query(
                        "SELECT post_id, COUNT(*) AS cnt FROM comments WHERE post_id = ANY($1) GROUP BY post_id",
                    )
                    .bind(&post_ids)
                    .fetch_all(&mut *conn)
                    .await
                    .map_err(|_| HttpError::internal())?;

                    let mut counts: HashMap<i64, i64> = HashMap::with_capacity(c_rows.len());
                    for r in c_rows {
                        let pid: i64 = r.try_get("post_id").map_err(|_| HttpError::internal())?;
                        let cnt: i64 = r.try_get("cnt").map_err(|_| HttpError::internal())?;
                        counts.insert(pid, cnt);
                    }

                    for item in &mut items {
                        item.user = users_by_id.get(&item.user_id).cloned();
                        item.comments_count = counts.get(&item.id).copied().unwrap_or(0);
                    }
                }

                let last_page = ((total + per_page - 1) / per_page).max(1);
                let (from, to) = if items.is_empty() {
                    (None, None)
                } else {
                    (Some(offset + 1), Some(offset + items.len() as i64))
                };

                json_response(
                    StatusCode::OK,
                    &PaginatedPostsDto {
                        data: items,
                        current_page: page,
                        per_page,
                        total,
                        last_page,
                        from,
                        to,
                    },
                )
            })
        }),
    );

    let post_pool = pool.clone();
    router.get(
        "/api/posts/{post}",
        Arc::new(move |req: Request| {
            let pool = post_pool.clone();
            Box::pin(async move {
                let id = req
                    .path_param("post")
                    .and_then(|v| v.parse::<i64>().ok())
                    .filter(|&n| n > 0)
                    .ok_or_else(|| HttpError::not_found("Post not found."))?;

                let row = sqlx::query(
                    "SELECT id, user_id, title, body, published_at, last_commented_at, created_at, updated_at \
                     FROM posts WHERE id = $1",
                )
                .bind(id)
                .fetch_optional(&pool)
                .await
                .map_err(|_| HttpError::internal())?
                .ok_or_else(|| HttpError::not_found("Post not found."))?;

                let dto = PostDto {
                    id: row.try_get("id").map_err(|_| HttpError::internal())?,
                    user_id: row.try_get("user_id").map_err(|_| HttpError::internal())?,
                    title: row.try_get("title").map_err(|_| HttpError::internal())?,
                    body: row.try_get("body").map_err(|_| HttpError::internal())?,
                    published_at: fmt_opt_ts(
                        row.try_get("published_at").map_err(|_| HttpError::internal())?,
                    ),
                    last_commented_at: fmt_opt_ts(
                        row.try_get("last_commented_at")
                            .map_err(|_| HttpError::internal())?,
                    ),
                    created_at: fmt_ts(
                        row.try_get("created_at").map_err(|_| HttpError::internal())?,
                    ),
                    updated_at: fmt_ts(
                        row.try_get("updated_at").map_err(|_| HttpError::internal())?,
                    ),
                };

                json_response(StatusCode::OK, &dto)
            })
        }),
    );

    let comment_pool = pool;
    router.post(
        "/api/posts/{post}/comments",
        Arc::new(move |req: Request| {
            let pool = comment_pool.clone();
            Box::pin(async move {
                let post_id = req
                    .path_param("post")
                    .and_then(|v| v.parse::<i64>().ok())
                    .filter(|&n| n > 0)
                    .ok_or_else(|| HttpError::not_found("Post not found."))?;

                let exists: bool =
                    sqlx::query_scalar("SELECT EXISTS(SELECT 1 FROM posts WHERE id = $1)")
                        .bind(post_id)
                        .fetch_one(&pool)
                        .await
                        .map_err(|_| HttpError::internal())?;
                if !exists {
                    return Err(HttpError::not_found("Post not found."));
                }

                let input: StoreCommentReq = req.json()?;
                let body = input.body.trim().to_owned();
                let mut errors: HashMap<&'static str, Vec<&'static str>> = HashMap::new();
                if body.is_empty() {
                    errors.insert("body", vec!["The body field is required."]);
                }
                if input.user_id <= 0 {
                    errors.insert("user_id", vec!["The user_id field is required."]);
                } else {
                    let user_exists: bool =
                        sqlx::query_scalar("SELECT EXISTS(SELECT 1 FROM users WHERE id = $1)")
                            .bind(input.user_id)
                            .fetch_one(&pool)
                            .await
                            .map_err(|_| HttpError::internal())?;
                    if !user_exists {
                        errors.insert("user_id", vec!["The selected user_id is invalid."]);
                    }
                }
                if !errors.is_empty() {
                    return json_response(
                        StatusCode::UNPROCESSABLE_ENTITY,
                        &ValidationEnvelope {
                            message: "The given data was invalid.",
                            errors,
                        },
                    );
                }

                let now_ts = Timestamp::now();
                let now_dt = jiff::tz::Offset::UTC
                    .to_datetime(now_ts)
                    .round(jiff::Unit::Second)
                    .map_err(|_| HttpError::internal())?;
                let pg_now = PgTimestamp(now_dt);

                let mut tx = pool.begin().await.map_err(|_| HttpError::internal())?;
                let row = sqlx::query(
                    "INSERT INTO comments (post_id, user_id, body, created_at, updated_at) \
                     VALUES ($1, $2, $3, $4, $5) \
                     RETURNING id, post_id, user_id, body, created_at, updated_at",
                )
                .bind(post_id)
                .bind(input.user_id)
                .bind(&body)
                .bind(pg_now)
                .bind(pg_now)
                .fetch_one(&mut *tx)
                .await
                .map_err(|_| HttpError::internal())?;

                sqlx::query("UPDATE posts SET last_commented_at = $1, updated_at = $1 WHERE id = $2")
                    .bind(pg_now)
                    .bind(post_id)
                    .execute(&mut *tx)
                    .await
                    .map_err(|_| HttpError::internal())?;

                tx.commit().await.map_err(|_| HttpError::internal())?;

                let dto = CommentDto {
                    id: row.try_get("id").map_err(|_| HttpError::internal())?,
                    post_id: row.try_get("post_id").map_err(|_| HttpError::internal())?,
                    user_id: row.try_get("user_id").map_err(|_| HttpError::internal())?,
                    body: row.try_get("body").map_err(|_| HttpError::internal())?,
                    created_at: fmt_ts(
                        row.try_get("created_at").map_err(|_| HttpError::internal())?,
                    ),
                    updated_at: fmt_ts(
                        row.try_get("updated_at").map_err(|_| HttpError::internal())?,
                    ),
                };

                json_response(StatusCode::CREATED, &dto)
            })
        }),
    );

    router
}

#[tokio::main]
async fn main() -> ExitCode {
    let filter = env::var("APP_LOG_LEVEL").unwrap_or_else(|_| "warn".to_owned());
    tracing_subscriber::fmt()
        .with_env_filter(tracing_subscriber::EnvFilter::new(filter))
        .init();

    let host = env::var("HTTP_HOST").unwrap_or_else(|_| "0.0.0.0".to_owned());
    let port: u16 = env::var("HTTP_PORT")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(8118);

    let mut app = AppBuilder::new(AppName::of("seroni-bench"));
    let db_decl = app.module(DatabaseModule);

    launch(app, env::args(), async move |boot: &mut Boot| {
        let dbs = Databases::connect(boot, &db_decl).await?;
        let db = dbs.require_default("seroni-bench")?;
        let pool = db.pool().clone();

        let router = build_router(pool);
        let config = DispatcherConfig {
            environment: env::var("APP_ENV").unwrap_or_else(|_| "production".to_owned()),
            health: Some(boot.health().clone()),
            metrics: Some(boot.metrics().clone()),
            drain: Some(boot.drain_signal()),
            unavailability: Some(boot.unavailability().clone()),
            ..DispatcherConfig::default()
        };
        let dispatcher = router
            .build(config)
            .map_err(|errs| StartupError::of(Some("http"), None, errs.join("; ")))?;

        let addr: SocketAddr = format!("{host}:{port}")
            .parse()
            .map_err(|e| StartupError::of(Some("http"), None, format!("invalid bind addr: {e}")))?;
        let listener = TcpListener::bind(addr)
            .await
            .map_err(|e| StartupError::of(Some("http"), None, format!("bind failed: {e}")))?;

        let drain = boot.drain_signal();
        tokio::spawn(async move {
            let _ = dispatcher.serve(listener, drain).await;
        });

        Ok(())
    })
    .await
}
