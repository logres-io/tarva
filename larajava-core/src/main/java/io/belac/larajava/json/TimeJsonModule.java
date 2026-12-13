package io.belac.larajava.json;

import tools.jackson.core.Version;
import tools.jackson.databind.JacksonModule;

/// Jackson module that writes `java.time` values the way Jackson does, faster.
final class TimeJsonModule extends JacksonModule {

  static final TimeJsonModule INSTANCE = new TimeJsonModule();

  private static final String NAME = "larajava-time";

  private TimeJsonModule() {}

  @Override
  public String getModuleName() {
    return NAME;
  }

  @Override
  public Version version() {
    return Version.unknownVersion();
  }

  @Override
  public Object getRegistrationId() {
    return NAME;
  }

  @Override
  public void setupModule(SetupContext context) {
    context.addSerializers(new TimeSerializers());
  }
}
