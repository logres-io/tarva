package dev.seroni.database;

import dev.seroni.ValueBased;

@ValueBased
record MissingColumnPost(long id, String subtitle) {}
