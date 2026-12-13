package io.belac.larajava.broadcast;

import io.belac.larajava.ValueBased;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// A serialized broadcast payload targeting one or more channels.
@ValueBased
public record BroadcastMessage(
    List<String> channels,
    String event,
    Map<String, @Nullable Object> data,
    @Nullable String exceptSocketId) {

  public BroadcastMessage {
    channels = List.copyOf(channels);
    data = Collections.unmodifiableMap(new LinkedHashMap<>(data));
  }
}
