package dev.seroni.process;

import dev.seroni.ValueBased;

@ValueBased
record FakeProcessRule(String pattern, ProcessAnswer answer) {}
