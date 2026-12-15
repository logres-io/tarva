package dev.tarva.redis;

import dev.tarva.ValueBased;

/// RESP2 64-bit signed integer reply (`:42\r\n`).
@ValueBased
public record RespInteger(long value) implements RespValue {}
