package io.belac.larajava.inertia;

/// The headers of the Inertia protocol.
final class InertiaHeaders {

  static final String INERTIA = "X-Inertia";
  static final String VERSION = "X-Inertia-Version";
  static final String PARTIAL_COMPONENT = "X-Inertia-Partial-Component";
  static final String PARTIAL_DATA = "X-Inertia-Partial-Data";
  static final String PARTIAL_EXCEPT = "X-Inertia-Partial-Except";
  static final String RESET = "X-Inertia-Reset";
  static final String ERROR_BAG = "X-Inertia-Error-Bag";
  static final String EXCEPT_ONCE = "X-Inertia-Except-Once-Props";
  static final String LOCATION = "X-Inertia-Location";
  static final String REDIRECT = "X-Inertia-Redirect";
  static final String INFINITE_SCROLL_MERGE_INTENT = "X-Inertia-Infinite-Scroll-Merge-Intent";

  private InertiaHeaders() {}
}
