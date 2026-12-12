package io.belac.larajava.database.model;

/// A typed `String` column descriptor adding `like`, `startsWith`, `endsWith` and `contains`.
public final class StringColumn<M> extends TypedColumn<M, String> {

  public StringColumn(String name) {
    super(name, String.class);
  }

  public Predicate<M> like(String pattern) {
    return new LikePredicate<>(name(), pattern, false, false);
  }

  public Predicate<M> notLike(String pattern) {
    return new LikePredicate<>(name(), pattern, false, true);
  }

  public Predicate<M> likeCaseSensitive(String pattern) {
    return new LikePredicate<>(name(), pattern, true, false);
  }

  /// Prefix match where `%` and `_` in `prefix` match literally.
  public Predicate<M> startsWith(String prefix) {
    return new LikePredicate<>(name(), escapeLike(prefix) + "%", false, false);
  }

  /// Suffix match where `%` and `_` in `suffix` match literally.
  public Predicate<M> endsWith(String suffix) {
    return new LikePredicate<>(name(), "%" + escapeLike(suffix), false, false);
  }

  /// Substring match where `%` and `_` in `substring` match literally.
  public Predicate<M> contains(String substring) {
    return new LikePredicate<>(name(), "%" + escapeLike(substring) + "%", false, false);
  }

  private static String escapeLike(String literal) {
    StringBuilder sb = new StringBuilder(literal.length() + 4);
    for (int i = 0; i < literal.length(); i++) {
      char c = literal.charAt(i);
      if (c == '\\' || c == '%' || c == '_') {
        sb.append('\\');
      }
      sb.append(c);
    }
    return sb.toString();
  }
}
