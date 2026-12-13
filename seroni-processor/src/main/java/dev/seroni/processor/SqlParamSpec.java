package dev.seroni.processor;

import javax.lang.model.type.TypeMirror;

/// One Java method parameter on a `@SqlQueries` interface method.
final class SqlParamSpec {

  final String name;
  final TypeMirror type;
  final boolean collection;
  final boolean nullable;

  SqlParamSpec(String name, TypeMirror type, boolean collection, boolean nullable) {
    this.name = name;
    this.type = type;
    this.collection = collection;
    this.nullable = nullable;
  }
}
