package dev.seroni.queue;

import dev.seroni.ValueBased;

@ValueBased
record ProcessInvoiceJob(long invoiceId, int cents) {}
