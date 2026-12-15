package dev.tarva.httpclient;

/// Sealed answer hierarchy for [HttpFake] test stubs.
public sealed interface FakeAnswer
    permits FakeResponse, FakeConnectionFailure, FakeSequence, FakeCallback {}
