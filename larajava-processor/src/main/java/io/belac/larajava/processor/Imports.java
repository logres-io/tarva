package io.belac.larajava.processor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;

/// The imports of one generated file. Each simple name stands for one type: the first type to
/// claim it is written by its simple name, any other by its qualified name.
final class Imports {

  /// Names the writer prints without asking: they must keep meaning `java.lang`.
  private static final List<String> JAVA_LANG =
      List.of("Class", "IllegalArgumentException", "Integer", "Object", "Override", "String");

  private final String packageName;
  private final Map<String, String> bySimpleName = new HashMap<>();
  private final TreeSet<String> imports = new TreeSet<>();

  Imports(String packageName) {
    this.packageName = packageName;
    for (String name : JAVA_LANG) {
      bySimpleName.put(name, "java.lang." + name);
    }
  }

  /// The name to write for a top-level type given by its qualified name.
  String use(String qualifiedName) {
    int dot = qualifiedName.lastIndexOf('.');
    return use(qualifiedName.substring(0, Math.max(dot, 0)), qualifiedName.substring(dot + 1));
  }

  /// The name to write for `type`, which may be nested (`Post.Status`).
  String use(TypeElement type) {
    StringBuilder nested = new StringBuilder();
    Element top = type;
    while (top.getEnclosingElement().getKind() != ElementKind.PACKAGE) {
      nested.insert(0, "." + top.getSimpleName());
      top = top.getEnclosingElement();
    }
    String qualified = ((TypeElement) top).getQualifiedName().toString();
    return use(qualified) + nested;
  }

  private String use(String pkg, String simpleName) {
    String qualified = pkg.isEmpty() ? simpleName : pkg + "." + simpleName;
    String owner = bySimpleName.putIfAbsent(simpleName, qualified);
    if (owner != null && !owner.equals(qualified)) {
      return qualified;
    }
    if (!pkg.equals("java.lang") && !pkg.equals(packageName)) {
      imports.add(qualified);
    }
    return simpleName;
  }

  /// The import lines, sorted.
  List<String> lines() {
    List<String> out = new ArrayList<>();
    for (String i : imports) {
      out.add("import " + i + ";");
    }
    return out;
  }
}
