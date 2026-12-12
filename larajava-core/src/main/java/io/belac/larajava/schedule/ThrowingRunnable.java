package io.belac.larajava.schedule;

/// Functional interface for scheduled task callbacks that may throw checked exceptions.
@FunctionalInterface
public interface ThrowingRunnable {

  void run() throws Exception;
}
