package dev.tarva.redis;

import dev.tarva.ValueBased;

/// RESP2 simple string (`+OK\r\n`).
@ValueBased
public record RespSimple(String value) implements RespValue {}
