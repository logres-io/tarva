package dev.seroni.http;

import dev.seroni.ValueBased;

/// No body.
@ValueBased
public record EmptyBody() implements ResponseBody {

  static final EmptyBody INSTANCE = new EmptyBody();

  @Override
  public int length() {
    return 0;
  }
}
