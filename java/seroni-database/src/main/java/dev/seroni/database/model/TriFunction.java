package dev.seroni.database.model;

/// Three-argument projection constructor function for
/// [ModelQuery#selectInto(TriFunction, TypedColumn, TypedColumn, TypedColumn)].
@FunctionalInterface
public interface TriFunction<A, B, C, R> {

  R apply(A a, B b, C c);
}
