package dev.tarva.redis;

import dev.tarva.ValueBased;

/// RESP2 error reply (`-ERR ...\r\n`).
@ValueBased
public record RespError(String message) implements RespValue {}
