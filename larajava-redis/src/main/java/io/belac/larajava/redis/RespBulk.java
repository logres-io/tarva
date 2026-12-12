package io.belac.larajava.redis;

import io.belac.larajava.ValueBased;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;

/// RESP2 bulk string reply (`$len\r\nbytes\r\n` or null bulk `$-1\r\n`).
@ValueBased
public record RespBulk(@Nullable byte[] value) implements RespValue {

  public @Nullable String asString() {
    return value == null ? null : new String(value, StandardCharsets.UTF_8);
  }
}
