package io.belac.larajava.hash;

import tools.jackson.core.Version;
import tools.jackson.databind.JacksonModule;

/// Jackson module that prevents [Password] and [PasswordHash] from being serialized to JSON.
public final class HashJsonModule extends JacksonModule {

  public static final HashJsonModule INSTANCE = new HashJsonModule();

  private static final String NAME = "larajava-hash";

  private HashJsonModule() {}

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
    context.addSerializers(new HashSerializers());
  }
}
