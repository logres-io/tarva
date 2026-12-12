/// Validation rules that read the database: `unique` and `exists`, by table or by model.
///
/// ```java
/// field(StoreUser_.EMAIL, required(), email(), ModelRules.unique(User.class).ignore(user))
/// ```
@NullMarked
package io.belac.larajava.database.validation;

import org.jspecify.annotations.NullMarked;
