/// Models: immutable records mapped to tables, with metadata written at compile time.
///
/// A record annotated with [dev.tarva.database.model.Model] gets a generated
/// `<Name>_` class from `tarva-processor`, which implements [dev.tarva.database.model.ModelMeta]
/// as ordinary source: column constants, a row mapper and copy methods, with no reflection.
@NullMarked
package dev.tarva.database.model;

import org.jspecify.annotations.NullMarked;
