---
title: Tarva Blood: Accounts and Security
lead: Logins, two-factor codes, social login, rate limits, encryption and signed webhooks.
---

:::warning Experimental
Tarva Blood is a preview on a pre-alpha language. Do not run it in production. See [Getting Started](../blood/).
:::

## Accounts

`tarva.hash_password`, `check_password`, `login`, `logout` and `require_user` cover a password login. The rest builds on them:

```blood
fn login(body: [u8]) -> LoggedIn fails { http.Answered } {
    // ... check the password, then:
    LoggedIn { two_factor: tarva.begin_login(user.id, remember)? == .NeedsCode }
}

fn two_factor_challenge(body: [u8]) -> User fails { http.Answered } {
    let input = tarva.Input.json(body)?
    let code = input.required_str("code", 50)
    input.validate()?
    if tarva.finish_login(code)? is .None { fail tarva.abort(422, "The code is not right.") }
    tarva.require_user<User>()?
}
```

| Feature | How |
|---|---|
| Two-factor login | `start_two_factor` returns the secret and a link for the QR code, and `confirm_two_factor` turns it on and returns recovery codes. A user who has it on is not logged in until `finish_login` gets a code |
| Remember me | `begin_login(id, true)`, or `remember_me()` after `login`. List the `tarva.RememberLogin(config)` layer between `VerifyCsrf` and `StartSession` |
| Email verification | Mail a link with `create_verification_token(id, email)`. When `use_verification_token` says yes, set `email_verified_at` |
| API tokens | `create_api_token(id, "laptop", ["posts:read"])` returns the token once. `require_token(req, "posts:read")?` answers 401 or 403 |
| Password resets | `create_reset_token` and `use_reset_token`, then `logout_everywhere(id)`, which also ends remember-me cookies |
| Google, GitHub, OpenID Connect | `oauth_redirect` and `oauth_user`, described [below](#log-in-with-google-github-or-openid-connect) |

Two-factor secrets are encrypted, so provide the `Encrypter` layer [below](#encryption). Ask for the password again before turning two-factor login on or off. Run `tarva.prune_tokens()` on a schedule. The [accounts app](https://github.com/logres-io/tarva/tree/main/blood/apps/accounts) uses all of it.

## Log In with Google, GitHub or OpenID Connect

`tarva.oauth_redirect` sends the browser to the provider, and `tarva.oauth_user` reads who came back:

```blood
@http.get(path: "/login/{provider}")
fn login_elsewhere(provider: str) -> http.Response fails { http.Answered }

@http.get(path: "/login/{provider}/callback")
@http.query_params(code, state)
fn login_callback(provider: str, code: Option<str>, state: Option<str>) -> http.Response fails { http.Answered }
```

```blood
fn login_elsewhere(provider: str) -> http.Response fails { http.Answered } { tarva.oauth_redirect(provider)? }

fn login_callback(provider: str, code: Option<str>, state: Option<str>) -> http.Response fails { http.Answered } {
    // None when they chose not to log in there.
    let .Some(found) = tarva.oauth_user(provider, code, state)? else { return tarva.redirect("/login") }
    let id = tarva.oauth_user_id(found)? ?? join_user(found)?
    tarva.redirect(if tarva.begin_login(id)? == .NeedsCode { "/two-factor-challenge" } else { "/" })
}
```

`join_user` is yours: it finds or makes the user, and calls `tarva.link_oauth(id, found)?` so that `oauth_user_id` knows them next time.

:::warning Joining by address
`found.email` is only there when the provider says it is verified. Join it to a user who already has that address only if they verified it in your app too. Otherwise someone can register your address first, and keep their password to the account you then use. Call `tarva.unlink_all_oauth(id)` when a password is reset, for the same reason. The [accounts app](https://github.com/logres-io/tarva/tree/main/blood/apps/accounts) does both.
:::

Add `tarva.OAuth` to what your routes need, and list the providers where the app starts, before it:

```blood
let providers: Vec<tarva.OAuthProvider> = []
if tarva.OAuthClient.from_env("GOOGLE") is .Some(client) { providers.push(tarva.OAuthProvider.google(client)) }
if tarva.OAuthClient.from_env("GITHUB") is .Some(client) { providers.push(tarva.OAuthProvider.github(client)) }

provide { http.DnsLookup, http.ClientFetch(http.ClientFetchConfig.default()), tarva.OAuthProviders(providers), WebLive, Web.Http.App, ... }
```

`from_env("GOOGLE")` reads `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` and `GOOGLE_REDIRECT_URI`, the full address of your callback route. For Keycloak, Okta, Auth0 or one Microsoft Entra tenant, `tarva.OAuthProvider.discover("sso", issuer, client)?` reads the rest from the issuer when the app starts. A provider on a private network needs `allow_private_ips: true` in the `ClientFetchConfig`. Some providers, Entra among them, do not say whether an address is verified, so `email` is empty: what they did say is in `found.raw`.

A user without a password gets `tarva.no_password()` as the hash, which nothing matches. In tests, provide `tarva.FakeOAuth(user)` and call `b.oauth("/login/google", "/login/google/callback")`.

The login uses PKCE and works once, in the browser that began it. Tarva Blood asks the provider who the user is over TLS and does not read ID tokens yet. The worker waits for the provider's answers, at most 10 seconds for each.

## Rate Limits

`tarva.throttle` counts an attempt, and answers 429 with `Retry-After` when there were too many. Call it before the work that it protects:

```blood
tarva.throttle("login:$email", 5, 60)? // 5 tries a minute
// ... check the password, then:
tarva.clear_attempts("login:$email")?
```

The counts are in the database, so all your servers share them. Run `tarva.prune_rate_limits()` on a schedule, as new projects do. Blood does not pass on the client's address, so limit by account or email. Anyone who knows an email can then hold up its logins until the time is over.


## Encryption

`Crypt` encrypts with AES-256-GCM, in the same format as the TypeScript port, so either can read what the other wrote with the same key.

```bash
export APP_KEY="base64:$(openssl rand -base64 32)"
```

```blood
let keys = tarva.AppKeys.from_env()?
provide { tarva.Encrypter(keys) } {
    let token = tarva.Crypt.encrypt("payroll-secret")?
    let plain = tarva.Crypt.decrypt(token) // Option<str>
}
```

To change the key, move the old one to `APP_PREVIOUS_KEYS`, separated by commas. It still decrypts, and new values use `APP_KEY`. Keep the keys safe: nothing can read the values without them. Blood's cryptography has not been audited.

## Signed Webhooks

Webhooks use the HMAC-SHA256 headers of the other ports ([Signed Webhooks](../webhooks/)). Send one from a job:

```blood
http.Client.execute(tarva.webhook(url, secret, body)?)
```

To receive them, check the request where you mount the routes:

```blood
fn hooks(mut r: http.At<Hooks.Http.Routes>) -> http.Response {
    tarva.check_webhook(r.req, [secret, old_secret]) catch { stopped => return stopped.answer.clone() }
    provide { HooksLive } { Hooks.Http.handle(mut r) }
}
```

A wrong signature, or one more than five minutes old, gets a 401. The sender has no session, so let the path past the CSRF check with `csrf_except: ["/hooks/*"]` in `SessionConfig`. The same request can arrive twice, so note the ids of events that must not happen twice.
