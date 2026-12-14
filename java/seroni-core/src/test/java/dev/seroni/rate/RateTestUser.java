package dev.seroni.rate;

import dev.seroni.ValueBased;
import dev.seroni.auth.Authenticatable;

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
