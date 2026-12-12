package io.belac.larajava.httpclient;

import io.belac.larajava.ValueBased;

@ValueBased
record FakeRule(String pattern, FakeAnswer answer) {}
