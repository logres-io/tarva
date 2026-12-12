/// The query builder:
/// `Query.table(db, "posts").whereEq("user_id", 1).latest("created_at").get(Post.class)`.
///
/// Every value is bound with `?`; table and column names are checked and quoted; raw SQL only
/// goes in through the `…Raw` methods and `DB.raw(...)`.
@NullMarked
package io.belac.larajava.database.query;

import org.jspecify.annotations.NullMarked;
