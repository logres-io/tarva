package dev.seroni.redis;

import dev.seroni.ValueBased;

/// RESP2 simple string (`+OK\r\n`).
@ValueBased
public record RespSimple(String value) implements RespValue {}
