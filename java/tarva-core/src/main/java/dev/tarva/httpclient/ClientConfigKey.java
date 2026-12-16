package dev.tarva.httpclient;

import dev.tarva.ValueBased;
import java.time.Duration;

/// Cache key for JDK [java.net.http.HttpClient] instances managed by [HttpClientService].
@ValueBased
record ClientConfigKey(
    Duration connectTimeout,
    boolean followRedirects,
    boolean verifyTls,
    boolean http3) {}
