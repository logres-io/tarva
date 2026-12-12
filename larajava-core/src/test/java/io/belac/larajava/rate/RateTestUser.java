package io.belac.larajava.rate;

import io.belac.larajava.ValueBased;
import io.belac.larajava.auth.Authenticatable;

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
