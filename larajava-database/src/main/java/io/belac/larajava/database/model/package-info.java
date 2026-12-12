/// Models: immutable records mapped to tables, with metadata written at compile time.
///
/// A record annotated with [io.belac.larajava.database.model.Model] gets a generated
/// `<Name>_` class from `larajava-processor`, which implements [io.belac.larajava.database.model.ModelMeta]
/// as ordinary source: column constants, a row mapper and copy methods, with no reflection.
@NullMarked
package io.belac.larajava.database.model;

import org.jspecify.annotations.NullMarked;
