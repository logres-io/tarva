package dev.tarva.queue;

import dev.tarva.ValueBased;

@ValueBased
record AuditLogJob(String action) implements AtDispatchJob {}
