package dev.tarva.crypt;

/// Sample record for [EncrypterTest] JSON encryption round-trips.
record SecretPayload(String access, String refresh, long expiresIn) {}
