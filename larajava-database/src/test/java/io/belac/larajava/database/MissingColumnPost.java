package io.belac.larajava.database;

import io.belac.larajava.ValueBased;

@ValueBased
record MissingColumnPost(long id, String subtitle) {}
