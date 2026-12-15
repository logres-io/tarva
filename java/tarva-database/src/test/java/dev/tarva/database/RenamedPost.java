package dev.tarva.database;

import dev.tarva.ValueBased;

@ValueBased
record RenamedPost(long id, @Column("title") String headline) {}
