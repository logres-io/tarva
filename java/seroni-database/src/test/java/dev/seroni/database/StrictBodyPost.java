package dev.seroni.database;

import dev.seroni.ValueBased;

@ValueBased
record StrictBodyPost(long id, String body) {}
