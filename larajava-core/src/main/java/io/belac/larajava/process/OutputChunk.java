package io.belac.larajava.process;

import io.belac.larajava.ValueBased;
import java.nio.charset.StandardCharsets;

/// One chunk of stdout or stderr delivered to an `onOutput` listener while a process runs.
@ValueBased
public record OutputChunk(OutputKind kind, byte[] bytes) {

  public String text() {
    return new String(bytes, StandardCharsets.UTF_8);
  }
}
