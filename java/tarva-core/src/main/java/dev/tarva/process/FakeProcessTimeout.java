package dev.tarva.process;

import dev.tarva.ValueBased;

/// Simulates a process timing out (total or idle) in [ProcessFake].
@ValueBased
public record FakeProcessTimeout(FakeProcessResult partial, boolean idle)
    implements ProcessAnswer {}
