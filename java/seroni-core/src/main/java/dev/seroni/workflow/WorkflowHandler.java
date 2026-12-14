package dev.seroni.workflow;

import org.jspecify.annotations.Nullable;

/// Durable workflow entry point receiving a replay-safe [WorkflowContext] and typed `input`.
@FunctionalInterface
public interface WorkflowHandler<I, O extends @Nullable Object> {

  O run(WorkflowContext ctx, I input) throws Exception;
}
