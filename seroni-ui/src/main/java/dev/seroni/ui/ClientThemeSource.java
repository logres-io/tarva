package dev.seroni.ui;

import dev.seroni.http.Request;

/// Resolves a per-tenant or per-client [ClientTheme] override for an incoming [Request].
@FunctionalInterface
public interface ClientThemeSource {

  /// Returns the theme override for `request`, or [ClientTheme#NONE] for no override.
  ClientTheme theme(Request request) throws Exception;
}
