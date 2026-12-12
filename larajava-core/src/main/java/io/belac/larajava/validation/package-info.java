/// Validation and form requests: `@Input` records, their generated binders, the rule library
/// and the 422 failure.
///
/// ```java
/// @Input
/// public record StorePost(String title, @Nullable String body) implements FormRequest {
///   public Authorization authorize() { return Authorization.allow(); }
///   public Rules rules() { return Rules.of(field(StorePost_.TITLE, required(), max(255))); }
/// }
///
/// StorePost form = request.validate(StorePost.class);
/// ```
@NullMarked
package io.belac.larajava.validation;

import org.jspecify.annotations.NullMarked;
