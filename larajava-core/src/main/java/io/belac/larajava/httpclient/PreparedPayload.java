package io.belac.larajava.httpclient;

import io.belac.larajava.ValueBased;
import java.util.Map;

@ValueBased
record PreparedPayload(
    Map<String, String> headers,
    byte[] bytes,
    Map<String, String> files) {}
