package io.belac.larajava.redis;

import io.belac.larajava.ValueBased;

/// RESP2 simple string (`+OK\r\n`).
@ValueBased
public record RespSimple(String value) implements RespValue {}
