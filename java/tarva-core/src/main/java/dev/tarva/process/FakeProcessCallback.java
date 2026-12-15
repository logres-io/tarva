package dev.tarva.process;

import dev.tarva.ValueBased;
import java.util.function.Function;

/// Dynamic fake answer computing a [ProcessAnswer] from the [RecordedCommand].
@ValueBased
public record FakeProcessCallback(Function<RecordedCommand, ProcessAnswer> handler)
    implements ProcessAnswer {}
