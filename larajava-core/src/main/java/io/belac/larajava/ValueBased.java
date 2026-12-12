package io.belac.larajava;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/// Marks a type that will become a value class (JEP 401) once that feature is final.
///
/// The contract, for larajava's own code and for code that uses the type:
///
/// - Compare with `equals`, never `==`. Two equal instances may or may not be the same object
///   today, and will be indistinguishable later.
/// - Never lock on an instance (`synchronized`), and never wait or notify on one.
/// - Never rely on identity: no `IdentityHashMap`, no `System.identityHashCode`, no weak or
///   soft references to an instance.
///
/// A type carrying this annotation is final and all its fields are final, so adding the `value`
/// keyword later changes nothing that code keeping to this contract can observe. The same rules
/// the JDK set for `Integer`, `Optional` and `LocalDate` before migrating them.
///
/// `ValueBasedContractTest` checks that every record in the framework carries this annotation.
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ValueBased {}
