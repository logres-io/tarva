package dev.seroni.processor;

import java.util.List;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

/// One checked query or mutation method on a `@SqlQueries` interface.
final class SqlMethodSpec {

  final String name;
  final List<SqlParamSpec> params;
  final String rewrittenSql;
  final List<String> boundParamNames;
  final boolean mutation;
  /// `VOID`, `LONG_COUNT`, `INT_COUNT`, `LIST`, `OPTIONAL`, `STREAM`, `ONE`, `NULLABLE_ONE`.
  final String returnKind;
  /// The method's exact Java return type.
  final TypeMirror returnType;
  /// For query methods: the element type (`R` in `List<R>`, `Optional<R>`, `Stream<R>`, or `R`).
  final TypeMirror elementType;
  /// Non-null when `elementType` is a record (either `@Model` or plain DTO record).
  final TypeElement recordElement;
  /// True when `recordElement` is annotated with `@Model` (uses `<Record>_.META`).
  final boolean modelRecord;
  /// Simple name of the generated DTO RowMapper class when `recordElement != null && !modelRecord`.
  final String dtoMapperSimpleName;

  SqlMethodSpec(
      String name,
      List<SqlParamSpec> params,
      String rewrittenSql,
      List<String> boundParamNames,
      boolean mutation,
      String returnKind,
      TypeMirror returnType,
      TypeMirror elementType,
      TypeElement recordElement,
      boolean modelRecord,
      String dtoMapperSimpleName) {
    this.name = name;
    this.params = List.copyOf(params);
    this.rewrittenSql = rewrittenSql;
    this.boundParamNames = List.copyOf(boundParamNames);
    this.mutation = mutation;
    this.returnKind = returnKind;
    this.returnType = returnType;
    this.elementType = elementType;
    this.recordElement = recordElement;
    this.modelRecord = modelRecord;
    this.dtoMapperSimpleName = dtoMapperSimpleName;
  }
}
