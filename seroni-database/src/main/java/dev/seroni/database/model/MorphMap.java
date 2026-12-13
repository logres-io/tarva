package dev.seroni.database.model;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Bidirectional registry mapping short polymorphic morph aliases (for example `"post"` →
/// `Post.class`) to `@Model` classes so database rows do not hardcode Java class names.
public final class MorphMap {

  private final Map<String, Class<?>> aliasToType = new LinkedHashMap<>();
  private final Map<Class<?>, String> typeToAlias = new LinkedHashMap<>();

  public MorphMap() {}

  public static MorphMap of(Map<String, Class<?>> mappings) {
    MorphMap map = new MorphMap();
    mappings.forEach(map::register);
    return map;
  }

  public MorphMap register(String alias, Class<?> modelType) {
    aliasToType.put(alias, modelType);
    typeToAlias.put(modelType, alias);
    return this;
  }

  /// Returns the morph alias for `modelType`, falling back to its simple class name if unregistered.
  public String aliasFor(Class<?> modelType) {
    String alias = typeToAlias.get(modelType);
    return alias != null ? alias : modelType.getSimpleName();
  }

  /// Returns the `@Model` class registered for `alias`, or `null` if unknown.
  public @Nullable Class<?> typeFor(String alias) {
    return aliasToType.get(alias);
  }
}
