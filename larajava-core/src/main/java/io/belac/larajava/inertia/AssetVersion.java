package io.belac.larajava.inertia;

import io.belac.larajava.http.Request;

/// The version of the application's assets. When it changes, the client loads the next page in
/// full to pick the new assets up.
@FunctionalInterface
public interface AssetVersion {

  String current(Request request);
}
