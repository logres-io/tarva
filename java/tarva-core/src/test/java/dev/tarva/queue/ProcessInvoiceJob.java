package dev.tarva.queue;

import dev.tarva.ValueBased;

@ValueBased
record ProcessInvoiceJob(long invoiceId, int cents) {}
