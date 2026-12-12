package io.belac.larajava.console;

import io.belac.larajava.ValueBased;
import java.nio.file.Path;

/// Result of writing a generated source file.
@ValueBased
record GeneratedFile(Path path, boolean packageInfoCreated) {}
