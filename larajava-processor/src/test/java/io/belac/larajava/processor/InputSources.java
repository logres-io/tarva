package io.belac.larajava.processor;

/// Test inputs in package `app`. Every file starts with the same six header lines, so the
/// body's first line is line 7.
final class InputSources {

  static final String HEADER = """
      package app;

      import io.belac.larajava.validation.*;
      import java.util.List;
      import org.jspecify.annotations.Nullable;

      """;

  /// A valid nested input the others can point at.
  static final SourceFile AUTHOR = input("Author", """
      @Input
      public record Author(String name, @Nullable String email) {}
      """);

  private InputSources() {}

  /// `app.<name>` with the header and `body`.
  static SourceFile input(String name, String body) {
    return SourceFile.of("app." + name, HEADER + body);
  }
}
