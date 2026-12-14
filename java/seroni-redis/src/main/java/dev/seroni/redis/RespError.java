package dev.seroni.redis;

import dev.seroni.ValueBased;

/// RESP2 error reply (`-ERR ...\r\n`).
@ValueBased
public record RespError(String message) implements RespValue {}
