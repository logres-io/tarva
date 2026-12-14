package dev.seroni.queue;

import dev.seroni.ValueBased;
import java.util.List;
import org.jspecify.annotations.Nullable;

@ValueBased
record ChainPayload(
    String chainId,
    List<ChainStep> steps,
    int index,
    @Nullable String queue,
    @Nullable String connection) {

  ChainPayload {
    steps = List.copyOf(steps);
  }
}
