package io.belac.larajava.process;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/// Returns a sequence of [ProcessAnswer]s in turn.
public final class FakeProcessSequence implements ProcessAnswer {

  private final List<ProcessAnswer> answers;
  private final AtomicInteger index = new AtomicInteger(0);
  private @Nullable ProcessAnswer whenEmpty;

  public FakeProcessSequence(List<ProcessAnswer> answers) {
    this.answers = List.copyOf(answers);
  }

  public FakeProcessSequence whenEmpty(ProcessAnswer fallback) {
    this.whenEmpty = fallback;
    return this;
  }

  ProcessAnswer next(String command) {
    int i = index.getAndIncrement();
    if (i < answers.size()) {
      return answers.get(i);
    }
    ProcessAnswer fallback = whenEmpty;
    if (fallback != null) {
      return fallback;
    }
    throw new StrayProcessException("process fake sequence exhausted for: " + command);
  }
}
