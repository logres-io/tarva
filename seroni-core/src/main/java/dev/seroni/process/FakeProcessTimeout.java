package dev.seroni.process;

import dev.seroni.ValueBased;

/// Simulates a process timing out (total or idle) in [ProcessFake].
@ValueBased
public record FakeProcessTimeout(FakeProcessResult partial, boolean idle)
    implements ProcessAnswer {}
