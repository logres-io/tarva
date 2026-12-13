package io.belac.larajava.broadcast;

import io.belac.larajava.ValueBased;

/// A broadcast channel: public (`orders`), private (`private-orders.1`), or presence
/// (`presence-room.5`).
@ValueBased
public record Channel(String name) {

  public Channel {
    if (name.isBlank()) {
      throw new IllegalArgumentException("channel name must not be blank");
    }
  }

  public static Channel of(String name) {
    return new Channel(name);
  }

  public static Channel privateChannel(String name) {
    return new Channel(name.startsWith("private-") ? name : "private-" + name);
  }

  public static Channel presence(String name) {
    return new Channel(name.startsWith("presence-") ? name : "presence-" + name);
  }

  public boolean isPrivate() {
    return name.startsWith("private-");
  }

  public boolean isPresence() {
    return name.startsWith("presence-");
  }

  /// Channel name without any `private-` or `presence-` prefix (used for authorizer matching).
  public String strippedName() {
    if (isPrivate()) {
      return name.substring("private-".length());
    }
    if (isPresence()) {
      return name.substring("presence-".length());
    }
    return name;
  }
}
