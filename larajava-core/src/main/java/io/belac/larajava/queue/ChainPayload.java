package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;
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
