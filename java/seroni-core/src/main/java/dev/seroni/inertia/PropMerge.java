package dev.seroni.inertia;

/// How the client combines a reloaded prop with the value it already has.
enum PropMerge {
  NONE,
  APPEND,
  PREPEND,
  DEEP
}
