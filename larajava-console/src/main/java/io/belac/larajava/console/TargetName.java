package io.belac.larajava.console;

import io.belac.larajava.ValueBased;
import java.util.List;

/// A parsed generator target such as `Post` or `Admin/Post`, split into optional lower-case
/// subpackages and a validated `StudlyCase` class name.
@ValueBased
record TargetName(List<String> subpackages, String className) {

  TargetName {
    subpackages = List.copyOf(subpackages);
  }

  /// Resolves the full Java package name beneath `basePackage` and an optional default
  /// `defaultSubpackage` (for example `"models"`).
  String packageName(String basePackage, String defaultSubpackage) {
    StringBuilder out = new StringBuilder(basePackage);
    if (!defaultSubpackage.isEmpty()) {
      out.append('.').append(defaultSubpackage);
    }
    for (String sub : subpackages) {
      out.append('.').append(sub);
    }
    return out.toString();
  }
}
