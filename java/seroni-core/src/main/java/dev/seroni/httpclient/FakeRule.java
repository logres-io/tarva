package dev.seroni.httpclient;

import dev.seroni.ValueBased;

@ValueBased
record FakeRule(String pattern, FakeAnswer answer) {}
