package io.belac.larajava.process;

import io.belac.larajava.ValueBased;

/// Simulates a process timing out (total or idle) in [ProcessFake].
@ValueBased
public record FakeProcessTimeout(FakeProcessResult partial, boolean idle)
    implements ProcessAnswer {}
