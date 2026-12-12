package io.belac.larajava.crypt;

import tools.jackson.core.Version;
import tools.jackson.databind.JacksonModule;

/// Jackson module that prevents [Encrypted] values from being serialized into JSON responses.
public final class CryptJsonModule extends JacksonModule {

  public static final CryptJsonModule INSTANCE = new CryptJsonModule();

  private static final String NAME = "larajava-crypt";

  private CryptJsonModule() {}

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
    context.addSerializers(new CryptSerializers());
  }
}
