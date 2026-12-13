package dev.seroni.queue;

import dev.seroni.ValueBased;

@ValueBased
record AuditLogJob(String action) implements AtDispatchJob {}
