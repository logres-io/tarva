package io.belac.larajava.process;

/// Sealed answer hierarchy for [ProcessFake] test stubs.
public sealed interface ProcessAnswer
    permits FakeProcessResult,
        FakeProcessTimeout,
        FakeProcessStartError,
        FakeProcessSequence,
        FakeProcessCallback {}
