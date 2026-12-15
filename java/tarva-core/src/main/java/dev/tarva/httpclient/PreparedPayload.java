package dev.tarva.httpclient;

import dev.tarva.ValueBased;
import java.util.Map;

@ValueBased
record PreparedPayload(
    Map<String, String> headers,
    byte[] bytes,
    Map<String, String> files) {}
