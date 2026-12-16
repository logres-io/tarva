package dev.tarva.httpclient;

import dev.tarva.ValueBased;

/// Outbound cookie attached via `PendingRequest.withCookies(Map, String)` and scoped to a domain.
@ValueBased
record RequestCookie(String name, String value, String domain) {}
