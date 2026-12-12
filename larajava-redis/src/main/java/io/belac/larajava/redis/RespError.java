package io.belac.larajava.redis;

import io.belac.larajava.ValueBased;

/// RESP2 error reply (`-ERR ...\r\n`).
@ValueBased
public record RespError(String message) implements RespValue {}
