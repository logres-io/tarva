package dev.seroni.mail;

import dev.seroni.ValueBased;
import java.time.Instant;

/// Receipt returned after a [Mailer] accepts an [Email] for delivery.
@ValueBased
public record SentMessage(String messageId, Email email, String mailer, Instant sentAt) {}
