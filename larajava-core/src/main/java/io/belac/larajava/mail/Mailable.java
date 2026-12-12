package io.belac.larajava.mail;

/// Reusable, strongly typed email definition (typically implemented by a `@ValueBased` record).
@FunctionalInterface
public interface Mailable {

  MailMessage build();
}
