---
title: HTTP, Inertia & Fakes
lead: Assert JSON paths, headers, cookies, Inertia components, queued jobs, emails, broadcasts, OIDC logins, and external processes.
---

## Built-In Test Doubles

| Subsystem | Test Double | What You Can Assert |
|---|---|---|
| HTTP & Sessions | `TestClient` / `TestResponse` | Status, headers, cookie jar, `assertJsonPath`, `assertSee`, `assertInertia` |
| Queues | `QueueFake` | `assertPushed(jobName, predicate)`, `assertNothingPushed()` |
| Mail | `MailFake` | `assertSent(predicate)` on subject, recipients, HTML/text |
| Broadcasting | `BroadcastFake` / `BroadcastManager` | `assertBroadcasted(channel, event)` |
| Enterprise OIDC | `OidcFake` | Deterministic code → `WorkforcePrincipal` exchange (zero network) |
| Processes | `ProcessFake` | Stub stdout/exit code by command prefix |
| Time | `MutableClock` | `travel(ms)`, `travelSeconds(s)`, `travelTo(date)`, `travelBack()` |
