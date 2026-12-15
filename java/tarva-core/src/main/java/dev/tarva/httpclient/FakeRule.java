package dev.tarva.httpclient;

import dev.tarva.ValueBased;

@ValueBased
record FakeRule(String pattern, FakeAnswer answer) {}
