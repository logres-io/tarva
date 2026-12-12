package io.belac.larajava.database.model;

import io.belac.larajava.ValueBased;
import java.util.List;

/// What [Models#sync] changed in a pivot table.
///
/// @param attached the related keys added, in the order given to `sync`
/// @param detached the related keys removed, in key order
@ValueBased
public record Changes(List<Object> attached, List<Object> detached) {

  /// Copies the lists, which are then unmodifiable.
  public Changes {
    attached = List.copyOf(attached);
    detached = List.copyOf(detached);
  }
}
