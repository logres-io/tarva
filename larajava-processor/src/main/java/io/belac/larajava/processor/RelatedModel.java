package io.belac.larajava.processor;

import java.util.Set;
import javax.lang.model.element.TypeElement;

/// What a relationship needs to know of the model it points at: its columns and key. Read from
/// the record itself (not its generated class), so it works within one round and across
/// compilations.
final class RelatedModel {

  final TypeElement type;
  /// The snake_case of the record name (`blog_post`).
  final String snakeName;
  final String keyColumn;
  final Set<String> columns;

  RelatedModel(TypeElement type, String keyColumn, Set<String> columns) {
    this.type = type;
    this.snakeName = Inflector.snake(type.getSimpleName().toString());
    this.keyColumn = keyColumn;
    this.columns = Set.copyOf(columns);
  }
}
