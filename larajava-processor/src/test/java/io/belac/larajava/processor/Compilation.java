package io.belac.larajava.processor;

import io.belac.larajava.ValueBased;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.tools.Diagnostic;
import javax.tools.JavaFileObject;

/// The outcome of a [TestCompiler] run.
///
/// @param success whether javac reported no error
/// @param diagnostics everything javac reported
/// @param generated the generated sources, by path relative to the source output (`app/Post_.java`)
/// @param classes the class output directory
@ValueBased
record Compilation(
    boolean success,
    List<Diagnostic<? extends JavaFileObject>> diagnostics,
    Map<String, String> generated,
    Path classes) {

  /// Errors as `line: message`.
  List<String> errors() {
    return of(Diagnostic.Kind.ERROR);
  }

  /// Warnings (mandatory or not) as `line: message`.
  List<String> warnings() {
    List<String> out = new ArrayList<>(of(Diagnostic.Kind.WARNING));
    out.addAll(of(Diagnostic.Kind.MANDATORY_WARNING));
    return out;
  }

  /// The generated source at `path`, failing when there is none.
  String source(String path) {
    String source = generated.get(path);
    if (source == null) {
      throw new AssertionError("no generated " + path + "; generated: " + generated.keySet()
          + "; diagnostics: " + diagnostics);
    }
    return source;
  }

  private List<String> of(Diagnostic.Kind kind) {
    return diagnostics.stream()
        .filter(d -> d.getKind() == kind)
        .map(d -> d.getLineNumber() + ": " + d.getMessage(Locale.ROOT))
        .toList();
  }
}
