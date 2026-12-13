package dev.seroni.crypto.pq;

import dev.seroni.ValueBased;

@ValueBased
record DigestResult(long length, String sha256Hex) {}
