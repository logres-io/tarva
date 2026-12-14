package dev.seroni.console;

import dev.seroni.ValueBased;
import java.nio.file.Path;

/// Result of writing a generated source file.
@ValueBased
record GeneratedFile(Path path, boolean packageInfoCreated) {}
