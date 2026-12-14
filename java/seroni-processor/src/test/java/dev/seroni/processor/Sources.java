package dev.seroni.processor;

/// Test models in package `app`. Every file starts with the same eight header lines, so the
/// body's first line is line 9.
final class Sources {

  static final String HEADER = """
      package app;

      import dev.seroni.database.Column;
      import dev.seroni.database.model.*;
      import java.time.Instant;
      import java.util.List;
      import org.jspecify.annotations.Nullable;

      """;

  /// A valid model the others can point at.
  static final SourceFile USER = model("User", """
      @Model
      public record User(long id, String name) {}
      """);

  private Sources() {}

  /// `app.<name>` with the header and `body`.
  static SourceFile model(String name, String body) {
    return SourceFile.of("app." + name, HEADER + body);
  }
}
