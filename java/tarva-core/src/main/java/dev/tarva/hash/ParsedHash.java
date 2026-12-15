package dev.tarva.hash;

import dev.tarva.ValueBased;

@ValueBased
record ParsedHash(int memoryKiB, int timeCost, int parallelism, byte[] salt, byte[] tag) {}
