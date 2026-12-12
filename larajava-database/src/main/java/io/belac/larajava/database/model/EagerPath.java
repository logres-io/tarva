package io.belac.larajava.database.model;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/// One relationship to eager-load, with the relationships to load on its related models.
/// Paths sharing a prefix share nodes, so `"comments", "comments.writer"` loads `comments`
/// once. Built and checked against the models when the paths are given, before any query.
final class EagerPath {

  final Relation relation;
  /// The dotted path up to this node, for messages.
  final String path;
  @Nullable UnaryOperator<ModelQuery<?>> constraint;
  final List<EagerPath> children = new ArrayList<>(2);

  private EagerPath(Relation relation, String path) {
    this.relation = relation;
    this.path = path;
  }

  /// Adds `path` (`comments.writer`) under `roots`, a tree for `meta`, and returns its last
  /// node. Throws [IllegalArgumentException] naming the model and the path for an unknown
  /// relationship.
  static EagerPath add(List<EagerPath> roots, ModelMeta<?> meta, String path) {
    if (path.isEmpty()) {
      throw new IllegalArgumentException("an eager-load path cannot be empty");
    }
    List<EagerPath> level = roots;
    ModelMeta<?> current = meta;
    EagerPath node = null;
    int start = 0;
    while (start <= path.length()) {
      int dot = path.indexOf('.', start);
      int end = dot < 0 ? path.length() : dot;
      String name = path.substring(start, end);
      node = find(level, name);
      if (node == null) {
        Relation relation = current.relation(name);
        if (relation == null) {
          throw new IllegalArgumentException(
              current.type().getSimpleName() + " has no relationship '" + name + "' (in '"
                  + path + "')");
        }
        node = new EagerPath(relation, path.substring(0, end));
        level.add(node);
      }
      level = node.children;
      current = ModelMeta.of(node.relation.related());
      start = end + 1;
    }
    return node;
  }

  private static @Nullable EagerPath find(List<EagerPath> level, String name) {
    for (EagerPath node : level) {
      if (node.relation.name().equals(name)) {
        return node;
      }
    }
    return null;
  }
}
