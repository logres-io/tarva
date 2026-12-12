package io.belac.larajava.processor;

/// A `@Count` component: a `@Nullable Integer` counting the rows of `relation`.
final class CountSpec implements ComponentSpec {

  final String name;
  final String relation;

  CountSpec(String name, String relation) {
    this.name = name;
    this.relation = relation;
  }

  @Override
  public String name() {
    return name;
  }
}
