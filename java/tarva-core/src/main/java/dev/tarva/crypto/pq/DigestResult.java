package dev.tarva.crypto.pq;

import dev.tarva.ValueBased;

@ValueBased
record DigestResult(long length, String sha256Hex) {}
