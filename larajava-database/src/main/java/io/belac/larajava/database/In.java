package io.belac.larajava.database;

import io.belac.larajava.ValueBased;
import java.util.Collection;
import java.util.List;

/// A list bound to one `?`, which becomes one placeholder per item: `where id in (?)` with
/// `DB.in(List.of(1, 2, 3))` runs `where id in (?, ?, ?)`. Made by `DB.in(collection)`.
@ValueBased
public record In(List<Object> values) {

  public In {
    if (values.isEmpty()) {
      throw new IllegalArgumentException("DB.in needs at least one value");
    }
    values = List.copyOf(values);
  }

  public static In of(Collection<?> values) {
    return new In(List.copyOf(values));
  }

  @Override
  public String toString() {
    return "In[" + values.size() + " values]";
  }
}
