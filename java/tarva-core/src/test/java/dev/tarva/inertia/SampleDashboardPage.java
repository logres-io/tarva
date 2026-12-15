package dev.tarva.inertia;

import dev.tarva.ValueBased;
import java.util.Map;
import org.jspecify.annotations.Nullable;

@ValueBased
record SampleDashboardPage(String user, int unreadCount) implements InertiaPageRecord {

  @Override
  public String component() {
    return "Dashboard/Index";
  }

  @Override
  public Map<String, @Nullable Object> toProps() {
    return Map.of("user", user, "unreadCount", unreadCount);
  }
}
