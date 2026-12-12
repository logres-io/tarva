package io.belac.larajava.process;

import io.belac.larajava.ValueBased;

@ValueBased
record FakeProcessRule(String pattern, ProcessAnswer answer) {}
