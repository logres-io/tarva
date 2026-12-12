package io.belac.larajava.redis;

import io.belac.larajava.ValueBased;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// RESP2 array reply (`*count\r\n...` or null array `*-1\r\n`).
@ValueBased
public record RespArray(@Nullable List<RespValue> elements) implements RespValue {}
