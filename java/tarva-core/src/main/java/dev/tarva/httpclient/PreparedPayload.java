package dev.tarva.httpclient;

import dev.tarva.ValueBased;
import java.nio.file.Path;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@ValueBased
record PreparedPayload(
    Map<String, String> headers,
    byte[] bytes,
    @Nullable Path bodyFile,
    Map<String, String> files) {}
