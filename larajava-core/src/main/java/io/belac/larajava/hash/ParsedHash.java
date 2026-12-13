package io.belac.larajava.hash;

import io.belac.larajava.ValueBased;

@ValueBased
record ParsedHash(int memoryKiB, int timeCost, int parallelism, byte[] salt, byte[] tag) {}
