/// The database layer: connections, raw queries, row mapping and transactions.
///
/// App code reads `DB.select(...)`, `DB.exec(...)` and `DB.transaction(...)`; the query builder,
/// schema builder and migrations sit in the sub-packages on top of [io.belac.larajava.database.Database].
@NullMarked
package io.belac.larajava.database;

import org.jspecify.annotations.NullMarked;
