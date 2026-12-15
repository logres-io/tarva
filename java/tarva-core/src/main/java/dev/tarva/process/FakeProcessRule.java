package dev.tarva.process;

import dev.tarva.ValueBased;

@ValueBased
record FakeProcessRule(String pattern, ProcessAnswer answer) {}
