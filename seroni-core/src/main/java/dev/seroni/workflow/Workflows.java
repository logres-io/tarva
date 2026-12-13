package dev.seroni.workflow;

import org.jspecify.annotations.Nullable;

/// Static facade forwarding to the active [WorkflowEngine].
public final class Workflows {

  private Workflows() {}

  public static <I, O extends @Nullable Object> void register(
      String name, Class<I> inputType, WorkflowHandler<I, O> handler) {
    WorkflowEngine.KEY.get().register(name, inputType, handler);
  }

  public static WorkflowInstance start(String name, Object input) {
    return WorkflowEngine.KEY.get().start(name, input);
  }

  public static WorkflowInstance resume(String id) {
    return WorkflowEngine.KEY.get().resume(id);
  }

  public static WorkflowInstance signal(String id, String signalName, @Nullable Object payload) {
    return WorkflowEngine.KEY.get().signal(id, signalName, payload);
  }

  public static int resumeDueTimers() {
    return WorkflowEngine.KEY.get().resumeDueTimers();
  }

  public static WorkflowInstance cancel(String id) {
    return WorkflowEngine.KEY.get().cancel(id);
  }

  public static @Nullable WorkflowInstance find(String id) {
    return WorkflowEngine.KEY.get().find(id);
  }

  public static <O> @Nullable O output(String id, Class<O> outputType) {
    return WorkflowEngine.KEY.get().output(id, outputType);
  }
}
