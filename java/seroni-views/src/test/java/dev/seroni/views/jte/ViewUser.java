package dev.seroni.views.jte;

import dev.seroni.ValueBased;
import dev.seroni.auth.Authenticatable;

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
