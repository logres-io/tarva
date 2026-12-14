package dev.seroni.workflow;

import org.jspecify.annotations.Nullable;

/// A single durable activity executed inside [WorkflowContext#step].
@FunctionalInterface
public interface WorkflowStep<T extends @Nullable Object> {

  T run() throws Exception;
}
