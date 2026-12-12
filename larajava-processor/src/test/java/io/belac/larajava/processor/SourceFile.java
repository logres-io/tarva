package io.belac.larajava.processor;

import java.net.URI;
import javax.tools.SimpleJavaFileObject;

/// A Java source file held in memory, for compiling test models.
final class SourceFile extends SimpleJavaFileObject {

  private final String code;

  private SourceFile(String qualifiedName, String code) {
    super(URI.create("string:///" + qualifiedName.replace('.', '/') + ".java"), Kind.SOURCE);
    this.code = code;
  }

  /// The source of the top-level type `qualifiedName`.
  static SourceFile of(String qualifiedName, String code) {
    return new SourceFile(qualifiedName, code);
  }

  @Override
  public CharSequence getCharContent(boolean ignoreEncodingErrors) {
    return code;
  }
}
