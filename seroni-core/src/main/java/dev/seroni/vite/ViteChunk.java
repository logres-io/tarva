package dev.seroni.vite;

import dev.seroni.ValueBased;
import java.util.List;

/// One entry of the build manifest: the built file, its stylesheets and the chunks it imports.
@ValueBased
record ViteChunk(String file, List<String> css, List<String> imports, String integrity) {}
