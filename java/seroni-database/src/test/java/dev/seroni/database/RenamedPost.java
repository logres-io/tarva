package dev.seroni.database;

import dev.seroni.ValueBased;

@ValueBased
record RenamedPost(long id, @Column("title") String headline) {}
