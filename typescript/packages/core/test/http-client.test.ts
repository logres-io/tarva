import assert from "node:assert/strict";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { createServer, type IncomingMessage, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, it } from "node:test";
import {
  Application,
  Attachment,
  ClientResponse,
  Context,
  Env,
  HTTP_CLIENT_KEY,
  Http,
  HttpConnectionError,
  HttpDecodeError,
  HttpFake,
  HttpStatusError,
  MutableClock,
  PendingRequest,
  StrayRequestError,
  TarvaRequest,
  TarvaResponse,
} from "@tarvajs/core";

async function readIncomingBody(req: IncomingMessage): Promise<Buffer> {
  const chunks: Buffer[] = [];
  for await (const chunk of req) {
    chunks.push(typeof chunk === "string" ? Buffer.from(chunk) : chunk);
  }
  return Buffer.concat(chunks);
}

async function startLocalServer(
  handler: (req: IncomingMessage, res: ServerResponse, body: Buffer) => void | Promise<void>,
): Promise<{ baseUrl: string; close: () => Promise<void> }> {
  const server = createServer(async (req, res) => {
    try {
      const body = await readIncomingBody(req);
      await handler(req, res, body);
    } catch (err) {
      res.statusCode = 500;
      res.end(String(err));
    }
  });
  await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", resolve));
  const addr = server.address() as AddressInfo;
  return {
    baseUrl: `http://127.0.0.1:${addr.port}`,
    close: () =>
      new Promise<void>((resolve, reject) => server.close((e) => (e ? reject(e) : resolve()))),
  };
}

describe("@tarvajs/core — Outbound HTTP Client (Http, PendingRequest, ClientResponse, StreamedResponse, HttpFake, Http.pool)", () => {
  it("executes real HTTP requests (JSON, form, multipart, files, redirects, sink, SSE, pool, timeout) against a local server", async () => {
    let flakyCount = 0;
    const server = await startLocalServer(async (req, res, body) => {
      const u = new URL(req.url ?? "/", "http://127.0.0.1");

      if (u.pathname === "/echo") {
        res.setHeader("Content-Type", "application/json");
        res.setHeader("Set-Cookie", ["session=abc123; Path=/; HttpOnly", "theme=dark; Path=/"]);
        res.end(
          JSON.stringify({
            method: req.method,
            path: u.pathname,
            query: Object.fromEntries(u.searchParams.entries()),
            headers: req.headers,
            body: body.toString("utf8"),
          }),
        );
        return;
      }

      if (u.pathname.startsWith("/items/")) {
        res.setHeader("Content-Type", "application/json");
        res.end(JSON.stringify({ pathname: u.pathname, query: u.search }));
        return;
      }

      if (u.pathname === "/redirect-1") {
        res.statusCode = 302;
        res.setHeader("Location", "/redirect-2");
        res.end();
        return;
      }

      if (u.pathname === "/redirect-2") {
        res.statusCode = 302;
        res.setHeader("Location", "/redirect-final");
        res.end();
        return;
      }

      if (u.pathname === "/redirect-final") {
        res.setHeader("Content-Type", "text/plain");
        res.end("arrived");
        return;
      }

      if (u.pathname === "/download") {
        res.setHeader("Content-Type", "application/octet-stream");
        res.end(Buffer.from("downloaded-binary-payload"));
        return;
      }

      if (u.pathname === "/sse") {
        res.statusCode = 200;
        res.setHeader("Content-Type", "text/event-stream; charset=utf-8");
        res.write(": comment line\n\n");
        res.write('id: 1\nevent: message\ndata: {"n":1}\n\n');
        res.write("id: 2\nevent: multi\ndata: line1\ndata: line2\n\n");
        res.end();
        return;
      }

      if (u.pathname === "/slow") {
        await new Promise((r) => setTimeout(r, 250));
        res.end("too-late");
        return;
      }

      if (u.pathname === "/flaky") {
        flakyCount++;
        if (flakyCount < 3) {
          res.statusCode = 503;
          res.setHeader("Retry-After", "0");
          res.end("unavailable");
          return;
        }
        res.setHeader("Content-Type", "application/json");
        res.end(JSON.stringify({ ok: true, attempts: flakyCount }));
        return;
      }

      if (u.pathname === "/pool/a") {
        await new Promise((r) => setTimeout(r, 20));
        res.setHeader("Content-Type", "application/json");
        res.end(JSON.stringify({ service: "a" }));
        return;
      }

      if (u.pathname === "/pool/b") {
        await new Promise((r) => setTimeout(r, 20));
        res.setHeader("Content-Type", "application/json");
        res.end(JSON.stringify({ service: "b" }));
        return;
      }

      res.statusCode = 404;
      res.end("not found");
    });

    const workDir = await mkdtemp(join(tmpdir(), "tarva-http-client-"));
    try {
      // 1. Standalone Http.* works outside an Application with defaults
      const standalone = await Http.baseUrl(server.baseUrl)
        .withToken("tok-123")
        .withUserAgent("CustomAgent/2.0")
        .withCookies({ pref: "compact" }, "127.0.0.1")
        .withCookies({ ignored: "yes" }, "other.example")
        .query("page", 2)
        .get("/echo", { tag: "ts" });

      assert.equal(standalone.ok(), true);
      assert.equal(standalone.successful(), true);
      assert.deepEqual(standalone.cookies(), { session: "abc123", theme: "dark" });
      assert.equal(standalone.headersList("set-cookie").length, 2);

      const echo = standalone.json<{
        method: string;
        query: Record<string, string>;
        headers: Record<string, string>;
      }>();
      assert.equal(echo.method, "GET");
      assert.equal(echo.query["page"], "2");
      assert.equal(echo.query["tag"], "ts");
      assert.equal(echo.headers["authorization"], "Bearer tok-123");
      assert.equal(echo.headers["user-agent"], "CustomAgent/2.0");
      assert.equal(echo.headers["cookie"], "pref=compact");

      // 2. URL templates: {name} single-segment percent-encoded, {+name} unencoded
      const templated = await Http.baseUrl(server.baseUrl)
        .withUrlParameters({ id: "a/b c", rest: "nested/path/file.json" })
        .getJson<{ pathname: string }>("/items/{id}/{+rest}");
      assert.equal(templated.pathname, "/items/a%2Fb%20c/nested/path/file.json");

      // 3. Basic auth, replaceHeaders, JSON verbs (postJson/putJson/patchJson/deleteJson)
      const postEcho = await Http.baseUrl(server.baseUrl)
        .withBasicAuth("ada", "secret")
        .postJson<{ method: string; headers: Record<string, string>; body: string }>("/echo", {
          hello: "world",
        });
      assert.equal(postEcho.method, "POST");
      assert.equal(
        postEcho.headers["authorization"],
        `Basic ${Buffer.from("ada:secret").toString("base64")}`,
      );
      assert.deepEqual(JSON.parse(postEcho.body), { hello: "world" });

      const putEcho = await Http.baseUrl(server.baseUrl).putJson<{ method: string }>("/echo", {
        x: 1,
      });
      assert.equal(putEcho.method, "PUT");

      const patchEcho = await Http.baseUrl(server.baseUrl).patchJson<{ method: string }>("/echo", {
        x: 2,
      });
      assert.equal(patchEcho.method, "PATCH");

      const delEcho = await Http.baseUrl(server.baseUrl).deleteJson<{ method: string }>("/echo");
      assert.equal(delEcho.method, "DELETE");

      const headRes = await Http.baseUrl(server.baseUrl).head("/echo");
      assert.equal(headRes.ok(), true);

      // 4. Form body & bodyFile
      const formEcho = await Http.baseUrl(server.baseUrl)
        .asForm()
        .post("/echo", { name: "Ada", active: true });
      const formParsed = formEcho.json<{ headers: Record<string, string>; body: string }>();
      assert.ok(formParsed.headers["content-type"]?.includes("application/x-www-form-urlencoded"));
      assert.equal(formParsed.body, "name=Ada&active=true");

      const uploadFilePath = join(workDir, "upload.txt");
      await writeFile(uploadFilePath, "file-contents-from-disk", "utf8");

      const bodyFileEcho = await Http.baseUrl(server.baseUrl)
        .bodyFile(uploadFilePath, "text/plain")
        .post("/echo");
      assert.equal(
        bodyFileEcho.json<{ body: string }>().body,
        "file-contents-from-disk",
      );

      // 5. Multipart with Attachment.of and Attachment.file
      const mpEcho = await Http.baseUrl(server.baseUrl)
        .form({ title: "Report" })
        .attach("inline", Attachment.of("hello-inline", "note.txt", "text/plain"))
        .attach("disk", Attachment.file(uploadFilePath, "disk.txt", "text/plain"))
        .post("/echo");
      const mpParsed = mpEcho.json<{ headers: Record<string, string>; body: string }>();
      assert.ok(mpParsed.headers["content-type"]?.includes("multipart/form-data; boundary="));
      assert.ok(mpParsed.body.includes('name="title"'));
      assert.ok(mpParsed.body.includes("Report"));
      assert.ok(mpParsed.body.includes('filename="note.txt"'));
      assert.ok(mpParsed.body.includes("hello-inline"));
      assert.ok(mpParsed.body.includes('filename="disk.txt"'));
      assert.ok(mpParsed.body.includes("file-contents-from-disk"));

      // 6. Redirects: default follow, withoutRedirecting(), maxRedirects()
      const followed = await Http.baseUrl(server.baseUrl).get("/redirect-1");
      assert.equal(followed.ok(), true);
      assert.equal(followed.text(), "arrived");
      assert.equal(followed.url, `${server.baseUrl}/redirect-final`);

      const noRedir = await Http.baseUrl(server.baseUrl).withoutRedirecting().get("/redirect-1");
      assert.equal(noRedir.found(), true);
      assert.equal(noRedir.redirect(), true);
      assert.equal(noRedir.header("location"), "/redirect-2");

      await assert.rejects(
        () => Http.baseUrl(server.baseUrl).maxRedirects(1).get("/redirect-1"),
        (err: unknown) => err instanceof HttpConnectionError && !err.isTimeout,
      );

      // 7. sink(filePath)
      const sinkPath = join(workDir, "nested", "saved.bin");
      const sinkRes = await Http.baseUrl(server.baseUrl).sink(sinkPath).get("/download");
      assert.equal(sinkRes.ok(), true);
      assert.equal(await readFile(sinkPath, "utf8"), "downloaded-binary-payload");

      // 8. StreamedResponse + SSE parsing (events() and forEachEvent())
      const streamed = await Http.baseUrl(server.baseUrl).stream("GET", "/sse");
      assert.equal(streamed.ok(), true);
      const events = [];
      for await (const ev of streamed.events()) {
        events.push(ev);
      }
      assert.equal(events.length, 2);
      assert.equal(events[0]!.id, "1");
      assert.equal(events[0]!.event, "message");
      assert.deepEqual(events[0]!.json<{ n: number }>(), { n: 1 });
      assert.equal(events[1]!.id, "2");
      assert.equal(events[1]!.event, "multi");
      assert.equal(events[1]!.data, "line1\nline2");

      const collectedViaCallback: string[] = [];
      const streamed2 = await Http.baseUrl(server.baseUrl).stream("GET", "/sse");
      await streamed2.forEachEvent((ev) => {
        collectedViaCallback.push(`${ev.event}:${ev.data}`);
      });
      assert.deepEqual(collectedViaCallback, ["message:{\"n\":1}", "multi:line1\nline2"]);

      // 9. Timeout produces HttpConnectionError with isTimeout === true
      await assert.rejects(
        () => Http.baseUrl(server.baseUrl).timeout(50).get("/slow"),
        (err: unknown) => err instanceof HttpConnectionError && err.isTimeout === true,
      );

      // 10. Real retry against flaky 503 endpoint
      const recovered = await Http.baseUrl(server.baseUrl).retry(3, 5).get("/flaky");
      assert.equal(recovered.ok(), true);
      assert.deepEqual(recovered.json(), { ok: true, attempts: 3 });

      // 11. Concurrent Http.pool fan-out
      const pooled = await Http.pool((pool) => {
        pool.as("a").baseUrl(server.baseUrl).get("/pool/a");
        pool.as("b").baseUrl(server.baseUrl).get("/pool/b");
      });
      assert.deepEqual(pooled["a"]!.json(), { service: "a" });
      assert.deepEqual(pooled["b"]!.json(), { service: "b" });

      // 12. allowStrayRequests lets matching local URLs pass through to the real network
      const passApp = Application.configure(Env.of({ APP_ENV: "testing" })).build();
      HttpFake.on(passApp)
        .preventStrayRequests()
        .allowStrayRequests("127.0.0.1:*");
      await passApp.call(async () => {
        const real = await Http.baseUrl(server.baseUrl).get("/redirect-final");
        assert.equal(real.text(), "arrived");
        await assert.rejects(
          () => Http.get("https://blocked.example/nope"),
          (err: unknown) => err instanceof StrayRequestError,
        );
      });
      await passApp.close();
    } finally {
      await rm(workDir, { recursive: true, force: true });
      await server.close();
    }
  });

  it("isolates HttpFake per Application, supports sequences, callbacks, stray prevention, traceparent, hooks, retries & Retry-After", async () => {
    const clock = new MutableClock("2026-12-16T12:00:00Z");

    const appA = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withClock(clock)
      .build();
    const appB = Application.configure(Env.of({ APP_ENV: "testing" })).build();

    assert.equal(
      appA.call(() => HTTP_CLIENT_KEY.isBound()),
      true,
    );

    // Install completely separate fakes on appA and appB (zero global leakage)
    const fakeA = HttpFake.on(appA)
      .respond("api.stripe.com/v1/charges*", HttpFake.json({ id: "ch_1", paid: true }, 201))
      .respond(
        "api.flaky.test/retry-delta",
        HttpFake.sequence(
          HttpFake.status(429).withHeader("Retry-After", "2"),
          HttpFake.json({ recovered: true }),
        ).whenEmpty(HttpFake.status(500)),
      )
      .respond(
        "api.flaky.test/retry-date",
        HttpFake.sequence(
          // 5 seconds after MutableClock ("2026-12-16T12:00:05 GMT")
          HttpFake.status(503).withHeader("Retry-After", "Wed, 16 Dec 2026 12:00:05 GMT"),
          HttpFake.json({ dateOk: true }),
        ),
      )
      .respond(
        "api.flaky.test/retry-too-long",
        HttpFake.sequence(
          HttpFake.status(429).withHeader("Retry-After", "60"),
          HttpFake.json({ shouldNotReach: true }),
        ),
      )
      .respond(
        "api.flaky.test/conn-fail",
        HttpFake.sequence(HttpFake.failedConnection(), HttpFake.timeoutFailure(), HttpFake.text("ok")),
      )
      .respond(
        "api.dynamic.test/*",
        HttpFake.callback((req) =>
          HttpFake.json({
            method: req.method,
            traceparent: req.header("traceparent"),
            hooked: req.header("x-hook"),
            isJson: req.isJson(),
            body: req.body.byteLength > 0 ? req.json() : null,
          }),
        ),
      )
      .preventStrayRequests();

    const fakeB = HttpFake.on(appB)
      .respond("*", HttpFake.json({ app: "B" }))
      .preventStrayRequests();

    // Immutable PendingRequest template check
    const template = PendingRequest.defaults()
      .baseUrl("https://api.stripe.com/v1")
      .withToken("sk_test_1");
    const derived = template.withHeader("Idempotency-Key", "idem-1");

    await appA.call(async () => {
      // Automatic W3C traceparent injection from Context
      Context.add("trace_id", "4bf92f3577b34da6a3ce929d0e0e4736");
      Context.add("span_id", "00f067aa0ba902b7");

      const charge = await derived.post("/charges", { amount: 500 });
      assert.equal(charge.created(), true);
      assert.deepEqual(charge.json(), { id: "ch_1", paid: true });

      // Template must NOT have Idempotency-Key from `derived`
      await template.post("/charges", { amount: 100 });
      const sentCharges = fakeA.sent();
      assert.equal(sentCharges[0]!.hasHeader("Idempotency-Key", "idem-1"), true);
      assert.equal(sentCharges[1]!.hasHeader("Idempotency-Key"), false);

      // Hooks + automatic traceparent
      const hookEvents: string[] = [];
      const dyn = await Http.beforeSending((req) => {
        hookEvents.push(`before:${req.method}`);
        req.setHeader("X-Hook", "applied");
      })
        .afterResponse((res) => {
          hookEvents.push(`after:${res.status}`);
        })
        .post("https://api.dynamic.test/echo", { msg: "hi" });
      assert.deepEqual(hookEvents, ["before:POST", "after:200"]);
      assert.deepEqual(dyn.json(), {
        method: "POST",
        traceparent: "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
        hooked: "applied",
        isJson: true,
        body: { msg: "hi" },
      });

      // Explicit traceparent is NOT overwritten
      const customTrace = await Http.withHeader(
        "traceparent",
        "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01",
      ).get("https://api.dynamic.test/custom");
      assert.equal(
        customTrace.json<{ traceparent: string }>().traceparent,
        "00-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-bbbbbbbbbbbbbbbb-01",
      );

      // Retry-After delta seconds within totalTimeout (skips real sleep when faked!)
      const started = performance.now();
      const r1 = await Http.retry(3, [100, 200])
        .totalTimeout(10_000)
        .get("https://api.flaky.test/retry-delta");
      assert.deepEqual(r1.json(), { recovered: true });
      assert.ok(performance.now() - started < 500, "faked retries should skip sleeping");

      // Retry-After HTTP date within totalTimeout
      const r2 = await Http.retry(2)
        .totalTimeout(10_000)
        .get("https://api.flaky.test/retry-date");
      assert.deepEqual(r2.json(), { dateOk: true });

      // Retry-After exceeding totalTimeout bails out without retrying
      await assert.rejects(
        () => Http.retry(3).totalTimeout(5_000).get("https://api.flaky.test/retry-too-long"),
        (err: unknown) => err instanceof HttpStatusError && err.status === 429,
      );

      // Retries recover across connection + timeout failures
      const r3 = await Http.retry(3).get("https://api.flaky.test/conn-fail");
      assert.equal(r3.text(), "ok");

      // Stray request prevention
      await assert.rejects(
        () => Http.get("https://unregistered.example/secret"),
        (err: unknown) => err instanceof StrayRequestError,
      );

      // redactUrl strips query & credentials from ClientResponse.url and error messages
      const redacted = await Http.redactUrl().get(
        "https://user:pass@api.dynamic.test/secret?api_key=xyz",
      );
      assert.equal(redacted.url, "https://api.dynamic.test/secret");

      // Http.* assertion shortcuts delegate to active Application's fake
      Http.assertSent((req) => req.url.includes("api.stripe.com/v1/charges"));
      Http.assertNotSent("never.called.example/*");
    });

    // appB saw zero requests from appA
    fakeB.assertNothingSent();
    await appB.call(async () => {
      const bRes = await Http.get("https://anything.example/b");
      assert.deepEqual(bRes.json(), { app: "B" });
      Http.assertSentCount(1);
      Http.assertSentInOrder(["anything.example/b"]);
    });

    // Verify retryWhen selectively skips retrying
    const appC = Application.configure(Env.of({ APP_ENV: "testing" })).build();
    await appC.call(async () => {
      Http.fake({
        "api.test/bad": HttpFake.status(400),
      });
      await assert.rejects(
        () =>
          Http.retry(3)
            .retryWhen((_err, res) => (res ? res.status >= 500 : true))
            .get("https://api.test/bad"),
        (err: unknown) => err instanceof HttpStatusError && err.status === 400,
      );
      // Should only have attempted once because retryWhen returned false for 400
      Http.assertSentCount(1);
    });

    await Promise.all([appA.close(), appB.close(), appC.close()]);
  });

  it("supports all ClientResponse status helpers, error helpers, and HttpDecodeError", () => {
    const mk = (status: number, body = "") =>
      new ClientResponse(status, {}, new TextEncoder().encode(body), "https://example.test/x");

    assert.equal(mk(200).ok(), true);
    assert.equal(mk(200).successful(), true);
    assert.equal(mk(201).created(), true);
    assert.equal(mk(202).accepted(), true);
    assert.equal(mk(204).noContent(), true);
    assert.equal(mk(301).movedPermanently(), true);
    assert.equal(mk(301).redirect(), true);
    assert.equal(mk(302).found(), true);
    assert.equal(mk(400).badRequest(), true);
    assert.equal(mk(400).clientError(), true);
    assert.equal(mk(400).failed(), true);
    assert.equal(mk(401).unauthorized(), true);
    assert.equal(mk(402).paymentRequired(), true);
    assert.equal(mk(403).forbidden(), true);
    assert.equal(mk(404).notFound(), true);
    assert.equal(mk(408).requestTimeout(), true);
    assert.equal(mk(409).conflict(), true);
    assert.equal(mk(422).unprocessableEntity(), true);
    assert.equal(mk(429).tooManyRequests(), true);
    assert.equal(mk(500).serverError(), true);
    assert.equal(mk(500).failed(), true);

    assert.equal(mk(200).ensureSuccessful().status, 200);
    assert.throws(() => mk(302).ensureSuccessful(), HttpStatusError);
    assert.equal(mk(302).throw().status, 302);
    assert.throws(() => mk(404).throw(), HttpStatusError);
    assert.throws(() => mk(404).throwIf(true), HttpStatusError);
    assert.equal(mk(404).throwIf(false).status, 404);
    assert.throws(() => mk(200).throwIf((r) => r.ok()), HttpStatusError);
    assert.throws(() => mk(404).throwUnless((r) => r.ok()), HttpStatusError);
    assert.equal(mk(200).throwUnless((r) => r.ok()).status, 200);

    let errSeen = 0;
    mk(500).onError((r) => {
      errSeen = r.status;
    });
    assert.equal(errSeen, 500);
    mk(200).onError(() => {
      errSeen = 999;
    });
    assert.equal(errSeen, 500);

    assert.throws(() => mk(200, "not-json").json(), HttpDecodeError);
  });

  it("enforces RouteBuilder whereUuid, whereAlpha, whereAlphaNumeric, whereUlid, and whereIn", async () => {
    const app = Application.configure(Env.of({ APP_ENV: "testing" }))
      .withRouting((r) => {
        r.get("/uuid/{id}", (req) => TarvaResponse.text(req.param("id"))).whereUuid("id");
        r.get("/alpha/{slug}", (req) => TarvaResponse.text(req.param("slug"))).whereAlpha("slug");
        r.get("/alnum/{code}", (req) => TarvaResponse.text(req.param("code"))).whereAlphaNumeric(
          "code",
        );
        r.get("/ulid/{id}", (req) => TarvaResponse.text(req.param("id"))).whereUlid("id");
        r.get("/status/{state}", (req) => TarvaResponse.text(req.param("state"))).whereIn("state", [
          "open",
          "closed",
          "in.progress",
        ]);
      })
      .build();

    const hit = async (path: string) => app.handle(TarvaRequest.of("GET", path));

    assert.equal((await hit("/uuid/550e8400-e29b-41d4-a716-446655440000")).status, 200);
    assert.equal((await hit("/uuid/not-a-uuid")).status, 404);

    assert.equal((await hit("/alpha/HelloWorld")).status, 200);
    assert.equal((await hit("/alpha/hello123")).status, 404);

    assert.equal((await hit("/alnum/abc123XYZ")).status, 200);
    assert.equal((await hit("/alnum/abc-123")).status, 404);

    assert.equal((await hit("/ulid/01ARZ3NDEKTSV4RRFFQ69G5FAV")).status, 200);
    assert.equal((await hit("/ulid/99ARZ3NDEKTSV4RRFFQ69G5FAV")).status, 404);
    assert.equal((await hit("/ulid/short")).status, 404);

    assert.equal((await hit("/status/open")).status, 200);
    assert.equal((await hit("/status/in.progress")).status, 200);
    assert.equal((await hit("/status/inXprogress")).status, 404);
    assert.equal((await hit("/status/pending")).status, 404);

    await app.close();
  });
});
