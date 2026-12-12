package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;

@ValueBased
record AuditLogJob(String action) implements AtDispatchJob {}
