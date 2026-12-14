package dev.seroni.workflow;

import dev.seroni.json.Json;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;

final class WorkflowRegistration<I, O extends @Nullable Object> {

  private final String name;
  private final Class<I> inputType;
  private final WorkflowHandler<I, O> handler;

  WorkflowRegistration(String name, Class<I> inputType, WorkflowHandler<I, O> handler) {
    this.name = name;
    this.inputType = inputType;
    this.handler = handler;
  }

  String name() {
    return name;
  }

  @Nullable Object invoke(WorkflowContext ctx, String inputJson) throws Exception {
    I input = Json.read(inputJson.getBytes(StandardCharsets.UTF_8), inputType);
    return handler.run(ctx, input);
  }
}
