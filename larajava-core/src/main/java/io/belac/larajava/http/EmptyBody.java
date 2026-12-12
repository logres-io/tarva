package io.belac.larajava.http;

import io.belac.larajava.ValueBased;

/// No body.
@ValueBased
public record EmptyBody() implements ResponseBody {

  static final EmptyBody INSTANCE = new EmptyBody();

  @Override
  public int length() {
    return 0;
  }
}
