package dev.tarva.rate;

import dev.tarva.ValueBased;
import dev.tarva.auth.Authenticatable;

@ValueBased
record RateTestUser(long id, String name) implements Authenticatable {

  @Override
  public String authIdentifier() {
    return Long.toString(id);
  }

  @Override
  public String authPassword() {
    return "";
  }
}
