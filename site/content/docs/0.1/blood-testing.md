---
title: Tarva Blood: Testing
lead: Requests, logins, uploads and jobs, tested without mocks.
---

:::warning Experimental
Tarva Blood is a preview on a pre-alpha language. Do not run it in production. See [Getting Started](../blood/).
:::

## A First Test

Tests are `test` blocks in files that end in `_tests.blood`. `tarva test` runs them all.

A test provides other layers, so there is nothing to mock. The `Browser` keeps cookies and sends the CSRF token:

```blood
test "a guest is sent to the login page" {
    provide { std.sys.Clock.Live, std.sys.Random.Live, std.Log.Null, sql.sqlite.Memory, tarva.DatabaseSession(tarva.SessionConfig {}), WebLive, Web.Http.App, tarva.StartSession(tarva.SessionConfig {}) } {
        migrate()?
        let guest = tarva.Browser.new()
        assert guest.get("/notes").status == 303
    }
}
```

`migrate` is your app's own, and the database is new and in memory for every test.


## The Browser

| Call | What it does |
|---|---|
| `Browser.new()` | A visitor who is not logged in |
| `Browser.acting_as(user_id)?` | One who is |
| `b.get(path)` | Opens a page. Redirects are not followed |
| `b.submit(path, [("text", "Hi")])` | Sends a form, with the CSRF token of the last page |
| `b.post<T>(path, value)` | Sends JSON |
| `b.upload(path, fields, files)` | Sends a form with files, made with `UploadedFile.fake(field, name)` |
| `b.oauth(start, callback)` | Logs in at a provider, with the `tarva.FakeOAuth(user)` layer |
| `b.forget_token()` | Stops sending the CSRF token, as another site would |

`tarva.body_text(res)` gives the text of an answer. Two browsers are two visitors, so you can check that one cannot touch what belongs to the other:

```blood
let ada = tarva.Browser.acting_as(1)?
let bob = tarva.Browser.acting_as(2)?
let _ = ada.submit("/notes", [("text", "Buy milk")])
assert tarva.body_text(ada.get("/notes")).contains("Buy milk")
assert bob.submit("/notes/1/delete", []).status == 403
```


## Layers for Tests

Provide another layer instead of a mock:

| Instead of | Provide |
|---|---|
| Your database | `sql.sqlite.Memory` |
| The clock | `std.sys.Clock.Fixed` |
| The log | `std.Log.Null` |
| The cache | `tarva.Cache.Memory(100)` |
| Mail | `tarva.Mailer.Log`, which prints it |
| Google or GitHub | `tarva.FakeOAuth(user)` |

Jobs do not run by themselves in a test. `tarva.work_once()?` runs the next one, and says whether there was one:

```blood
tarva.dispatch<User>("welcome", user)?
provide { std.sys.Host } { provide { tarva.Mailer.Log, AppJobs } { while tarva.work_once()? {} } }
assert tarva.failed_jobs()?.len() == 0
```

