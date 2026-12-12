package io.belac.larajava.notification;

import io.belac.larajava.ValueBased;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// On-demand [Notifiable] routing directly to channel targets without a persisted user model
/// (matching Laravel's `Notification::route(...)`).
@ValueBased
public record AnonymousNotifiable(Map<String, String> routes) implements Notifiable {

  public AnonymousNotifiable {
    routes = Map.copyOf(routes);
  }

  public static AnonymousNotifiable of(String channel, String target) {
    return new AnonymousNotifiable(Map.of(channel, target));
  }

  public AnonymousNotifiable route(String channel, String target) {
    Map<String, String> next = new LinkedHashMap<>(routes);
    next.put(channel, target);
    return new AnonymousNotifiable(next);
  }

  public void send(Notification notification) {
    Notify.send(this, notification);
  }

  @Override
  public String notifiableType() {
    return "anonymous";
  }

  @Override
  public String notifiableId() {
    return "anonymous";
  }

  @Override
  public @Nullable String routeNotificationFor(String channel) {
    return routes.get(channel);
  }
}
