package dev.seroni.inertia;

import dev.seroni.ValueBased;
import java.util.List;

/// A page as the server-side rendering server rendered it: the elements for the document's
/// head, and the markup of the body.
@ValueBased
record SsrPage(List<String> head, String body) {}
