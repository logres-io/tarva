package dev.tarva.database.migrations;

import dev.tarva.ValueBased;
import org.jspecify.annotations.Nullable;

/// One line of `status()`. `batch` is null for a migration that has not run.
@ValueBased
public record MigrationStatus(String migration, @Nullable Integer batch, MigrationState state) {}
