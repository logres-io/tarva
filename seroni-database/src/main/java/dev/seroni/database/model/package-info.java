/// Models: immutable records mapped to tables, with metadata written at compile time.
///
/// A record annotated with [dev.seroni.database.model.Model] gets a generated
/// `<Name>_` class from `seroni-processor`, which implements [dev.seroni.database.model.ModelMeta]
/// as ordinary source: column constants, a row mapper and copy methods, with no reflection.
@NullMarked
package dev.seroni.database.model;

import org.jspecify.annotations.NullMarked;
