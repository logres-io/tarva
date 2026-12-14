/// The database layer: connections, raw queries, row mapping and transactions.
///
/// App code reads `DB.select(...)`, `DB.exec(...)` and `DB.transaction(...)`; the query builder,
/// schema builder and migrations sit in the sub-packages on top of [dev.seroni.database.Database].
@NullMarked
package dev.seroni.database;

import org.jspecify.annotations.NullMarked;
