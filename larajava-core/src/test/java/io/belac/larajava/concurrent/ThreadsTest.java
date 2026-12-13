package io.belac.larajava.concurrent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ThreadsTest {

  @Test
  void ioAndTimersAreVirtualAndCpuIsPlatform() throws Exception {
    try (Threads threads = Threads.create(2)) {
      assertThat(threads.io().submit(() -> Thread.currentThread().isVirtual()).get()).isTrue();
      ScheduledFuture<Boolean> tick =
          threads.scheduler().schedule(() -> Thread.currentThread().isVirtual(), 1, TimeUnit.MILLISECONDS);
      assertThat(tick.get()).isTrue();
      assertThat(threads.compute(() -> Thread.currentThread().isVirtual())).isFalse();
      assertThat(threads.compute(() -> Thread.currentThread().getName())).startsWith("cpu-");
      assertThat(threads.cpuThreads()).isEqualTo(2);
    }
  }

  @Test
  void libraryThreadFactoriesMakeVirtualThreads() {
    Thread t = Threads.virtual("db-pool").newThread(() -> {});
    assertThat(t.isVirtual()).isTrue();
    assertThat(t.getName()).isEqualTo("db-pool-0");
  }

  @Test
  void computeRethrowsTheTasksOwnException() {
    try (Threads threads = Threads.create(1)) {
      assertThatThrownBy(() -> threads.compute(() -> { throw new IllegalArgumentException("bad"); }))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessage("bad");
    }
  }

  @Test
  void refusesAnEmptyCpuPool() {
    assertThatThrownBy(() -> Threads.create(0)).hasMessageContaining("at least one");
  }
}
