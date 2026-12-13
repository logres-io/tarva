package dev.seroni.redis;

import dev.seroni.ValueBased;

/// RESP2 64-bit signed integer reply (`:42\r\n`).
@ValueBased
public record RespInteger(long value) implements RespValue {}
