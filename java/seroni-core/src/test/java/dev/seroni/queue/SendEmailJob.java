package dev.seroni.queue;

import dev.seroni.ValueBased;

@ValueBased
record SendEmailJob(long userId, String email) {}
