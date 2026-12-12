package io.belac.larajava.mail;

import io.belac.larajava.foundation.Application;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/// Per-application mail fake for tests, matching Laravel's `Mail::fake()`. Intercepts both sent
/// and queued emails and restores real delivery on [#close()].
public final class MailFake implements AutoCloseable {

  private final MailManager manager;
  private final CopyOnWriteArrayList<SentMail> recorded = new CopyOnWriteArrayList<>();

  private MailFake(MailManager manager) {
    this.manager = manager;
    manager.installFake(this);
  }

  public static MailFake on(Application app) {
    MailManager[] holder = new MailManager[1];
    app.run(() -> holder[0] = MailManager.KEY.get());
    return new MailFake(holder[0]);
  }

  void record(SentMail mail) {
    recorded.add(mail);
  }

  public List<SentMail> all() {
    return List.copyOf(recorded);
  }

  public List<SentMail> sent() {
    List<SentMail> out = new ArrayList<>();
    for (SentMail m : recorded) {
      if (!m.queued()) {
        out.add(m);
      }
    }
    return List.copyOf(out);
  }

  public List<SentMail> queued() {
    List<SentMail> out = new ArrayList<>();
    for (SentMail m : recorded) {
      if (m.queued()) {
        out.add(m);
      }
    }
    return List.copyOf(out);
  }

  public <M extends Mailable> List<M> sent(Class<M> type) {
    return filterByType(type, false);
  }

  public <M extends Mailable> List<M> queued(Class<M> type) {
    return filterByType(type, true);
  }

  public <M extends Mailable> void assertSent(Class<M> type) {
    if (sent(type).isEmpty()) {
      throw new AssertionError("expected mailable " + type.getSimpleName() + " to be sent");
    }
  }

  public <M extends Mailable> void assertSent(Class<M> type, Predicate<M> predicate) {
    for (M m : sent(type)) {
      if (predicate.test(m)) {
        return;
      }
    }
    throw new AssertionError(
        "expected mailable " + type.getSimpleName() + " matching predicate to be sent");
  }

  public <M extends Mailable> void assertSentTo(String email, Class<M> type) {
    for (SentMail record : recorded) {
      if (!record.queued() && type.isInstance(record.mailable()) && record.email().hasRecipient(email)) {
        return;
      }
    }
    throw new AssertionError(
        "expected mailable " + type.getSimpleName() + " to be sent to " + email);
  }

  public void assertSentTo(String email, Predicate<Email> predicate) {
    for (SentMail record : recorded) {
      if (!record.queued() && record.email().hasRecipient(email) && predicate.test(record.email())) {
        return;
      }
    }
    throw new AssertionError("expected email matching predicate to be sent to " + email);
  }

  public <M extends Mailable> void assertSentTimes(Class<M> type, int expected) {
    int actual = sent(type).size();
    if (actual != expected) {
      throw new AssertionError(
          "expected " + type.getSimpleName() + " sent " + expected + " times, got " + actual);
    }
  }

  public <M extends Mailable> void assertNotSent(Class<M> type) {
    int actual = sent(type).size();
    if (actual > 0) {
      throw new AssertionError(
          "expected " + type.getSimpleName() + " not to be sent, got " + actual);
    }
  }

  public <M extends Mailable> void assertQueued(Class<M> type) {
    if (queued(type).isEmpty()) {
      throw new AssertionError("expected mailable " + type.getSimpleName() + " to be queued");
    }
  }

  public <M extends Mailable> void assertQueued(Class<M> type, Predicate<M> predicate) {
    for (M m : queued(type)) {
      if (predicate.test(m)) {
        return;
      }
    }
    throw new AssertionError(
        "expected mailable " + type.getSimpleName() + " matching predicate to be queued");
  }

  public <M extends Mailable> void assertQueuedTo(String email, Class<M> type) {
    for (SentMail record : recorded) {
      if (record.queued() && type.isInstance(record.mailable()) && record.email().hasRecipient(email)) {
        return;
      }
    }
    throw new AssertionError(
        "expected mailable " + type.getSimpleName() + " to be queued to " + email);
  }

  public <M extends Mailable> void assertNotQueued(Class<M> type) {
    int actual = queued(type).size();
    if (actual > 0) {
      throw new AssertionError(
          "expected " + type.getSimpleName() + " not to be queued, got " + actual);
    }
  }

  public void assertNothingSent() {
    if (!sent().isEmpty()) {
      throw new AssertionError("expected no emails sent, got " + sent().size());
    }
  }

  public void assertNothingQueued() {
    if (!queued().isEmpty()) {
      throw new AssertionError("expected no emails queued, got " + queued().size());
    }
  }

  private <M extends Mailable> List<M> filterByType(Class<M> type, boolean queued) {
    List<M> out = new ArrayList<>();
    for (SentMail record : recorded) {
      if (record.queued() == queued && type.isInstance(record.mailable())) {
        out.add(type.cast(record.mailable()));
      }
    }
    return List.copyOf(out);
  }

  @Override
  public void close() {
    manager.installFake(null);
  }
}
