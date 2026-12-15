package dev.tarva.console;

import dev.tarva.ValueBased;
import java.nio.file.Path;

/// Result of writing a generated source file.
@ValueBased
record GeneratedFile(Path path, boolean packageInfoCreated) {}
