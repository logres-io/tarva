package app.services;

import io.belac.larajava.ValueBased;
import io.belac.larajava.foundation.BootContext;
import io.belac.larajava.foundation.ServiceKey;
import java.time.InstantSource;

/// The app's shared services, built once at boot. Like `services/services.go` in Laravel Go:
/// no container, just a record.
@ValueBased
public record Services(Greeter greeter, InstantSource clock, String apiToken) {

  public static final ServiceKey<Services> KEY = ServiceKey.create("services");

  /// The services bound to this request, command or task.
  public static Services from() {
    return KEY.get();
  }

  public static Services boot(BootContext ctx) {
    return new Services(
        new Greeter(ctx.clock(), ctx.config().appName()),
        ctx.clock(),
        ctx.config().string("api.token", ""));
  }
}
