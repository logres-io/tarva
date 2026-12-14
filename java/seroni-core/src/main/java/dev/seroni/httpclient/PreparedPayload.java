package dev.seroni.httpclient;

import dev.seroni.ValueBased;
import java.util.Map;

@ValueBased
record PreparedPayload(
    Map<String, String> headers,
    byte[] bytes,
    Map<String, String> files) {}
