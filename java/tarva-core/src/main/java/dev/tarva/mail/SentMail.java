package dev.tarva.mail;

import dev.tarva.ValueBased;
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
