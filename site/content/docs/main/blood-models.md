---
title: Tarva Blood: Models, Cache and Files
lead: Queries, relations and transactions, and the cache, locks, storage and events.
---

:::warning Experimental
Tarva Blood is a preview on a pre-alpha language. Do not run it in production. See [Getting Started](../blood/).
:::

## Models and Relations

```blood
@derive(sql.Table, std.Json)
@sql.Table(name: "posts")
pub struct Post { id: i64, user_id: i64, title: str }

fn rename(id: i64, title: str) -> Post needs { sql.Db, std.Log, std.sys.Clock } fails { http.Answered } {
    tarva.update<Post>(id, ["title"], [sql.text(title)])?
}

fn posts_by_user(ids: [i64]) -> Map<i64, Vec<Post>> needs { sql.Db, std.Log } fails { http.Answered } {
    tarva.has_many<Post>("user_id", ids, |p| p.user_id)?
}
```

- `find`, `find_or_fail`, `get`, `first`, `count`, `paginate`, `create`, `update` and `delete` work on any model.
- `create` and `update` fill `created_at` and `updated_at` if the model has them. A `deleted_at` field turns on soft deletes.
- `update_if_version` answers 409 when someone else saved the row first.
- `has_many`, `belongs_to_many` and `find_many` load a relation for a whole list with one query. There is no lazy loading.

## Transactions and SQL

`tarva.transaction` commits when its function returns, and undoes everything when it fails. Put the queries in a function of their own, and call it inside `sql.InTx`:

```blood
fn pay(order: Order) -> Order needs { sql.Db, std.Log, std.sys.Clock } fails { http.Answered } {
    tarva.transaction<Order>(|tx| { provide { sql.InTx(tx) } { mark_paid(order)? } })?
}

fn mark_paid(order: Order) -> Order needs { sql.Db, std.Log, std.sys.Clock } fails { http.Answered } {
    tarva.dispatch<i64>("send-receipt", order.id)?
    tarva.update<Order>(order.id, ["status"], [sql.text("paid")])?
}
```

Jobs, notifications and broadcasts made inside it exist only if it commits.

For a query of your own, write `sql"... $value"`. Blood sends `$value` apart from the text, so it cannot change the query. Never build SQL by joining strings.


## Cache, Locks, Files and Events

```blood
fn top_posts() -> Vec<i64> needs { tarva.Cache, sql.Db, std.Log } fails { http.Answered } {
    tarva.remember<Vec<i64>>("top-posts", 60, || { slow_query()? })?
}

fn save_avatar(user_id: i64, bytes: [u8]) needs { tarva.Storage, tarva.Events } fails { http.Answered } {
    tarva.Storage.put("avatars/$user_id.png", bytes)?
    tarva.emit<i64>("avatar.changed", user_id)?
}
```

Choose where they live once, where the app starts:

| Service | Layers |
|---|---|
| `tarva.Cache` | `Cache.Database`, `Cache.Memory(max)`, or `RedisCache` from the `tarva.redis` package |
| `tarva.Storage` | `Storage.Local(folder)`, or `Storage.S3(config)` for S3, R2 and other compatible buckets |
| `tarva.Events` | A layer you write, with a `handle` function. It runs before `emit` returns |

`tarva.lock(name, seconds)` returns a token when the lock is free, and `tarva.unlock(name, token)` releases only your own.

`Storage.files("invoices")?` returns the path of every file in a folder and the folders below it. It reads them all into memory, with one request for each 1,000 files in a bucket, so keep a table of files that you search or show in pages.

For a private file in a bucket, `config.temporary_url("invoices/42.pdf", 900)?` makes a link that works for 900 seconds, at most a week. The browser then gets the file from the bucket, so check that this user may read it before you make the link. `Storage.S3` reads the usual `AWS_*` variables, with `AWS_SESSION_TOKEN` for temporary keys, and signs with the [`aws`](https://github.com/adonm/blood-aws) package.
