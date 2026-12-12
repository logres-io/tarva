package io.belac.larajava.database.model;

import tools.jackson.core.Version;
import tools.jackson.databind.JacksonModule;

/// The Jackson module that writes `@Model` records as Laravel does: columns under their column
/// names with explicit `null`s, then the loaded relationships and counts. `Database.open`
/// installs it in the application mapper with `Json.install`.
public final class ModelJsonModule extends JacksonModule {

  /// The module; installing it more than once is harmless.
  public static final ModelJsonModule INSTANCE = new ModelJsonModule();

  private static final String NAME = "larajava-models";

  private ModelJsonModule() {}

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
    context.addSerializers(new ModelSerializers());
  }
}
