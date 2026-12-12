package io.belac.larajava.inertia;

/// When a page sends a prop.
enum PropLoad {
  /// On a full visit, and on a partial reload that asks for it.
  EAGER,
  /// On every visit, even a partial reload that asks for other props.
  ALWAYS,
  /// Only on a partial reload that asks for it.
  OPTIONAL,
  /// Left out of the first visit; the client asks for it once the page has rendered.
  DEFERRED
}
