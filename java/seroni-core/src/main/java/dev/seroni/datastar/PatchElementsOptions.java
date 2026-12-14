package dev.seroni.datastar;

import dev.seroni.ValueBased;
import org.jspecify.annotations.Nullable;

/// Options for [ServerSentEventGenerator#patchElements(String, PatchElementsOptions)].
@ValueBased
public record PatchElementsOptions(
    @Nullable String selector,
    ElementPatchMode mode,
    boolean useViewTransition,
    Namespace namespace,
    @Nullable String eventId,
    long retryMillis) {

  public static PatchElementsOptions defaults() {
    return new PatchElementsOptions(
        null,
        ElementPatchMode.OUTER,
        false,
        Namespace.HTML,
        null,
        ServerSentEventGenerator.DEFAULT_RETRY_MILLIS);
  }

  public PatchElementsOptions selector(String value) {
    return new PatchElementsOptions(value, mode, useViewTransition, namespace, eventId, retryMillis);
  }

  public PatchElementsOptions mode(ElementPatchMode value) {
    return new PatchElementsOptions(selector, value, useViewTransition, namespace, eventId, retryMillis);
  }

  public PatchElementsOptions useViewTransition(boolean value) {
    return new PatchElementsOptions(selector, mode, value, namespace, eventId, retryMillis);
  }

  public PatchElementsOptions namespace(Namespace value) {
    return new PatchElementsOptions(selector, mode, useViewTransition, value, eventId, retryMillis);
  }

  public PatchElementsOptions eventId(String value) {
    return new PatchElementsOptions(selector, mode, useViewTransition, namespace, value, retryMillis);
  }

  public PatchElementsOptions retry(long millis) {
    return new PatchElementsOptions(selector, mode, useViewTransition, namespace, eventId, millis);
  }
}
