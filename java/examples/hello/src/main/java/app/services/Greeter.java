package app.services;

import java.time.InstantSource;
import java.time.ZoneOffset;

/// Says hello according to the time of day (UTC), read from the injected clock.
public final class Greeter {

  private final InstantSource clock;
  private final String appName;

  public Greeter(InstantSource clock, String appName) {
    this.clock = clock;
    this.appName = appName;
  }

  public String greet(String name) {
    int hour = clock.instant().atZone(ZoneOffset.UTC).getHour();
    String part = hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening";
    return part + ", " + name + ", from " + appName + ".";
  }
}
