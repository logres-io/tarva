package dev.tarva.database;

import dev.tarva.ValueBased;

@ValueBased
record MissingColumnPost(long id, String subtitle) {}
