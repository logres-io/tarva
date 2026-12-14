package dev.seroni.hash;

import dev.seroni.ValueBased;

@ValueBased
record ParsedHash(int memoryKiB, int timeCost, int parallelism, byte[] salt, byte[] tag) {}
