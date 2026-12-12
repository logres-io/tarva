package io.belac.larajava.database.schema;

import io.belac.larajava.ValueBased;
import org.jspecify.annotations.Nullable;

/// One rename or drop asked of an [Blueprint] in `alter`. `to` is the new name of a rename.
@ValueBased
record Alteration(AlterKind kind, String name, @Nullable String to) {}
