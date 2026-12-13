package io.belac.larajava.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class NativeMetadataProcessorTest {

  @Test
  void generatesGraalVmReflectConfigForModelsAndInputs(@TempDir Path dir) throws Exception {
    String modelSrc =
        """
        package app.models;
        import io.belac.larajava.database.model.Model;

        @Model
        public record Widget(long id, String name) {}
        """;
    String inputSrc =
        """
        package app.inputs;
        import io.belac.larajava.validation.Input;

        @Input
        public record CreateWidgetInput(String name) {}
        """;

    Compilation result =
        TestCompiler.compile(
            dir,
            true,
            List.of(),
            List.of(),
            List.of(
                SourceFile.of("app.models.Widget", modelSrc),
                SourceFile.of("app.inputs.CreateWidgetInput", inputSrc)));

    assertThat(result.success()).as("errors: %s", result.errors()).isTrue();

    Path classesDir = dir.resolve("classes");
    Path modelMeta = classesDir.resolve("META-INF/native-image/larajava-models/reflect-config.json");
    Path inputMeta = classesDir.resolve("META-INF/native-image/larajava-inputs/reflect-config.json");

    assertThat(modelMeta).exists();
    assertThat(Files.readString(modelMeta))
        .contains("\"name\": \"app.models.Widget\"")
        .contains("\"name\": \"app.models.Widget_\"")
        .contains("\"name\": \"app.models.Widget_Rows\"");

    assertThat(inputMeta).exists();
    assertThat(Files.readString(inputMeta))
        .contains("\"name\": \"app.inputs.CreateWidgetInput\"")
        .contains("\"name\": \"app.inputs.CreateWidgetInput_\"");
  }
}
