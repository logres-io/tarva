package dev.seroni.redis;

/// A decoded RESP2 protocol value returned by Redis/Valkey.
public sealed interface RespValue
    permits RespSimple, RespError, RespInteger, RespBulk, RespArray {}
