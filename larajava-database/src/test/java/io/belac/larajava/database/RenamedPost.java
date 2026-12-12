package io.belac.larajava.database;

import io.belac.larajava.ValueBased;

@ValueBased
record RenamedPost(long id, @Column("title") String headline) {}
