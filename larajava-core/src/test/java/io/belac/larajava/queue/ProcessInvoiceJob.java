package io.belac.larajava.queue;

import io.belac.larajava.ValueBased;

@ValueBased
record ProcessInvoiceJob(long invoiceId, int cents) {}
