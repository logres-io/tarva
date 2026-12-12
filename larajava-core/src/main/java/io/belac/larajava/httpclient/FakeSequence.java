package io.belac.larajava.httpclient;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/// Returns a sequence of [FakeAnswer]s in turn (ideal for testing retries).
public final class FakeSequence implements FakeAnswer {

  private final List<FakeAnswer> answers;
  private final AtomicInteger index = new AtomicInteger(0);
  private @Nullable FakeAnswer whenEmpty;

  public FakeSequence(List<FakeAnswer> answers) {
    this.answers = List.copyOf(answers);
  }

  /// Answer returned for every call after the sequence is exhausted (otherwise throws
  /// [StrayRequestException]).
  public FakeSequence whenEmpty(FakeAnswer fallback) {
    this.whenEmpty = fallback;
    return this;
  }

  FakeAnswer next(String method, String url) {
    int i = index.getAndIncrement();
    if (i < answers.size()) {
      return answers.get(i);
    }
    FakeAnswer fallback = whenEmpty;
    if (fallback != null) {
      return fallback;
    }
    throw new StrayRequestException(
        "HTTP fake sequence exhausted for " + method + " " + url);
  }
}
