package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;

@ValueBased
record SendEmailJob(long userId, String email) {}
