---
title: Tarva Blood: Routes and Validation
lead: Handlers, error pages, forms, file uploads, public files and languages.
---

:::warning Experimental
Tarva Blood is a preview on a pre-alpha language. Do not run it in production. See [Getting Started](../blood/).
:::

## Routes and Handlers

Routes are a `service`, and a `layer` implements it. A function lists the services it needs and the ways it can fail, and the compiler checks both:

```blood
@derive(http.Api)
@http.Api(prefix: "/api")
pub service Api {
    @http.get(path: "/posts/{post}")
    fn show(post: str) -> Post fails { http.Answered }
}

pub layer ApiLive: Api needs { sql.Db, std.Log } {
    fn show(post: str) -> Post fails { http.Answered } {
        tarva.find_or_fail<Post>(tarva.route_id(post)?)?
    }
}
```

`fail tarva.abort(status, message)` stops a request, as `abort()` does in the other ports. Middleware is a layer around the app, and the last one listed is the outermost.

List `tarva.JsonErrors, tarva.ErrorPage.Plain, tarva.HtmlErrors` after the app, as new projects do. A browser then gets a page for an error, and other clients and paths under `/api` get `{"message": "..."}`. Clients see the message you pass to `abort`, so put no secrets in it. For pages in your own style, write a layer and list it in place of `ErrorPage.Plain`:

```blood
layer ShopErrors: tarva.ErrorPage {
    fn render(status: u16, message: str) -> html.Html {
        let out = html.Buffer.new()
        out.element("h1", [], if status == 404 { "We cannot find that page" } else { "Something went wrong" })
        out.element("p", [], message)
        out.finish()
    }
}
```

## Validation

A form request decides who may send a form and what it must hold. All errors come back together, as a 422:

```blood
pub struct StorePost { title: str, tags: Vec<str> }

impl tarva.FormRequest for StorePost {
    fn authorize(user_id: Option<i64>) -> bool { user_id is .Some(_) }
    fn read(mut input: tarva.Input) -> StorePost {
        StorePost { title: input.required_str("title", 200), tags: input.strings("tags", 5) }
    }
}

fn store(body: [u8]) -> str needs { tarva.Session } fails { http.Answered } {
    let form = tarva.form<StorePost>(body)?
    form.title.clone()
}
```

## File Uploads

`Input.form` reads forms with files too. Give the page's form `enctype="multipart/form-data"`, and its route a `max_body`, since a route takes 1 MB unless it says otherwise:

```blood
@http.post(path: "/avatar", max_body: 5_000_000)
@http.raw_body(body)
fn store(body: [u8]) -> http.Response fails { http.Answered }
```

```blood
fn store(body: [u8]) -> http.Response fails { http.Answered } {
    let input = tarva.Input.form(body)?
    let avatar = input.required_file("avatar", tarva.FileRules { types: ["png", "jpg"], max_bytes: 2_000_000 })
    input.validate_or_back("/profile")?
    let path = avatar.store("avatars")? // avatars/5f0c….png, in tarva.Storage
    ...
}
```

`optional_file` gives `.None` when nothing was sent, and `files(field, max, rules)` reads an input with `multiple`. The type comes from what the file holds, not from its name or what the browser said, and so does the extension that `store` uses. Show `avatar.name` to people, but do not use it as a path. A larger body than `max_body` answers 413 before your route runs. The file stays in memory until the request ends.

Send a file back with `tarva.download(path)`, which makes browsers save it. Do not show a user's `svg` or `html` file inside your site: it can run scripts there.

In a test, `Browser.upload` sends the form:

```blood
let res = b.upload("/avatar", [("caption", "Me")], [tarva.UploadedFile.fake("avatar", "me.png")])
```

## Public Files, CORS and Security Headers

New projects list the first and the last of these layers in `main.blood`. Add `HandleCors` when pages on another site call your app:

```blood
provide {
    tarva.DatabaseSession(session), WebLive, Web.Http.App, tarva.VerifyCsrf(session), tarva.StartSession(session),
    tarva.JsonErrors, tarva.ErrorPage.Plain, tarva.HtmlErrors,
    tarva.PublicFiles(tarva.PublicFilesConfig.from_env()),
    tarva.HandleCors(tarva.CorsConfig.from_env()),
    tarva.SecurityHeaders(tarva.SecurityHeadersConfig { content_security_policy: "default-src 'self'" }),
    tarva.RequestLog,
} { ... }
```

`PublicFiles` serves the folder `public`, or `APP_PUBLIC_DIR`, when no route matches. It answers with an `ETag`, ranges and `304`s, and browsers keep files under `/build/assets/` for a year. Paths with a part that starts with a dot, such as `/.env`, are never served. A file is read into memory, so one over 16 MB answers 413 unless you raise `max_bytes`. `tarva build` makes only the executable: deploy the `public` folder beside it.

`HandleCors` allows nobody until `CORS_ALLOWED_ORIGINS` lists sites, such as `https://app.example.com,https://admin.example.com`. The other settings are `CORS_PATHS` (such as `api/*`), `CORS_ALLOWED_METHODS`, `CORS_ALLOWED_HEADERS`, `CORS_EXPOSED_HEADERS`, `CORS_SUPPORTS_CREDENTIALS` and `CORS_MAX_AGE`. Unlike in the other ports, origins are compared exactly, and `*` together with credentials allows nobody.

`SecurityHeaders` sends `X-Content-Type-Options`, `X-Frame-Options` and `Referrer-Policy`, and `Strict-Transport-Security` and `Content-Security-Policy` when you set them. A route that sets one of these itself keeps its own.

## Localization

Fill a catalog from JSON, then provide `tarva.Translations(catalog)` before the app in each worker, and `tarva.SetLocale(["en", "af"])` after it:

```blood
let catalog = tarva.Catalog.new("en")
catalog.add("en", r#"{"cart": {"title": "Hello, :name", "items": "{0} Nothing|{1} One item|[2,*] :count items"}}"#)?
catalog.add("af", r#"{"cart": {"title": "Hallo, :name"}}"#)?

tarva.t("cart.title", [("name", user.name)])
tarva.choice("cart.items", 3)
```

`SetLocale` picks the language from `?lang=`, then from the browser's `Accept-Language`, then the first in the list. For a language the user saved, call `tarva.Lang.set_locale(user.locale)` in the handler. A message missing from `pt-BR` is looked up in `pt`, then in the fallback. Messages are not escaped, so add them to a page with `html.Buffer.text`, which does it.
