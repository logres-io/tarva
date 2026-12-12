package io.belac.larajava.views.jte;

import io.belac.larajava.ValueBased;
import io.belac.larajava.auth.Authenticatable;

@ValueBased
public record ViewUser(long id, String name) implements Authenticatable {

  @Override
  public String authIdentifier() {
    return Long.toString(id);
  }

  @Override
  public String authPassword() {
    return "";
  }
}
