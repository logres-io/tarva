package dev.seroni.datastar;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// Options for [ServerSentEventGenerator#patchSignals(String, PatchSignalsOptions)].
@ValueBased
public record PatchSignalsOptions(
    boolean onlyIfMissing,
    @Nullable String eventId,
    long retryMillis) {

  public static PatchSignalsOptions defaults() {
    return new PatchSignalsOptions(false, null, ServerSentEventGenerator.DEFAULT_RETRY_MILLIS);
  }

  public PatchSignalsOptions onlyIfMissing(boolean value) {
    return new PatchSignalsOptions(value, eventId, retryMillis);
  }

  public PatchSignalsOptions eventId(String value) {
    return new PatchSignalsOptions(onlyIfMissing, value, retryMillis);
  }

  public PatchSignalsOptions retry(long millis) {
    return new PatchSignalsOptions(onlyIfMissing, eventId, millis);
  }
}
