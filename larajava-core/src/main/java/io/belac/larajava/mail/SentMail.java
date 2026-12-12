package io.belac.larajava.mail;

import io.belac.larajava.ValueBased;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/// Captured mail dispatch recorded by [MailFake].
@ValueBased
public record SentMail(
    Email email,
    @Nullable Mailable mailable,
    String mailer,
    boolean queued,
    Duration delay) {}
