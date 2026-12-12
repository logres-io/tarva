package io.belac.larajava.head;

import io.belac.larajava.foundation.ServiceKey;
import java.util.function.IntFunction;
import org.jspecify.annotations.Nullable;

/// Application-wide defaults for [Head] metadata, registered via `withServices(HeadConfig.KEY, ...)`.
public final class HeadConfig {

  public static final ServiceKey<HeadConfig> KEY = ServiceKey.create("head_config");

  private final Head defaults;
  private final @Nullable IntFunction<Head> errorHead;

  public HeadConfig(Head defaults, @Nullable IntFunction<Head> errorHead) {
    this.defaults = defaults;
    this.errorHead = errorHead;
  }

  public static HeadConfig of(Head defaults) {
    return new HeadConfig(defaults, null);
  }

  public static HeadConfig of(Head defaults, IntFunction<Head> errorHead) {
    return new HeadConfig(defaults, errorHead);
  }

  public Head defaults() {
    return defaults;
  }

  public @Nullable Head forErrorStatus(int status) {
    return errorHead == null ? null : errorHead.apply(status);
  }
}
