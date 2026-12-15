package dev.tarva.queue;

import dev.tarva.ValueBased;

@ValueBased
record SendEmailJob(long userId, String email) {}
