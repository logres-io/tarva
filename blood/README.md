# Tarva Blood (experimental)

Tarva's conventions on [Blood](https://blood-lang.org), a native-code language with no garbage
collector. This is a first slice, not a supported port: Blood 0.0.19 is a pre-alpha with no
compatibility promise, and its cryptography and TLS are unaudited. **Do not use it in production.**

| Path | What it holds |
|---|---|
| `tarva/` | The framework package, over Blood's own `http` and `sql` packages |
| `apps/posts/` | The posts API that [`bench/`](../bench/README.md) measures on every port |

## Run it

```sh
# Install Blood (macOS 15+ on Apple Silicon, or Linux), then from this directory:
blood check && blood test
DATABASE_URL=postgres://postgres@127.0.0.1:55432/bench_tarva_blood HTTP_PORT=8000 blood run posts.main
```

`workspace.blood` pins the compiler. `blood` downloads that version if you have another.

## What an app looks like

```blood
@derive(http.Api)
@http.api(prefix: "/api")
pub service Api {
    @http.get(path: "/posts/{post}")
    fn show(post: str) -> Post fails { http.Answered }
}

pub layer ApiLive: Api needs { sql.Db, std.Log } {
    fn show(post: str) -> Post fails { http.Answered } {
        tarva.find_or_fail<Post>(tarva.route_id(post)?)?
    }
}

provide { sql.pg.Pooled(pool), ApiLive, Api.App, tarva.JsonErrors, tarva.RequestLog } { ... }
```

| Tarva | Here |
|---|---|
| Routes and controllers | A `service` with `@derive(http.Api)`, and a `layer` that implements it |
| Middleware | A layer that wraps `http.App`. The last one listed is the outermost |
| `abort(404)`, exceptions | `fail tarva.not_found()`, `fail tarva.abort(status, message)` |
| Models | `@derive(sql.Table)`, plus `find_or_fail`, `create`, `paginate`, `find_many`, `count_by` |
| Validation | `tarva.Input`: read each field, then `input.validate()?` answers 422 with every error |
| `DB.transaction` | `tarva.transaction`, with queries inside `provide { sql.InTx(tx) }` |
| Fakes in tests | Provide another layer: `sql.sqlite.Memory`, `std.sys.Clock.Fixed` |

## Limits to know about

- **A runtime trap stops the server.** Integer overflow or an index out of range in a handler ends
  the process (exit 101), so run it under a supervisor.
- **One request at a time per worker.** A worker waits for its query, so run about as many workers
  as database connections. On macOS the kernel gives every connection to one worker, so measure
  concurrency on Linux.
- **A dropped database connection costs one 500.** The pool notices when a query fails on it. Set
  `test_on_checkout` in `sql.pg.PoolConfig` to check first, for one more round trip per query.
- **Middleware wraps a whole app.** There are no per-route middleware or named groups yet.
- Building on Linux needs Clang 19 or later, though Blood asks for 16: 0.0.19 emits an LLVM
  intrinsic without declaring it.
- Not started: auth, sessions, CSRF, queues, mail, events, views, relations beyond `find_many`, and
  `tarva new --blood`.
