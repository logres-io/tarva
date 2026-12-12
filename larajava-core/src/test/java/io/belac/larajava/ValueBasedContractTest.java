package io.belac.larajava;

import static org.assertj.core.api.Assertions.assertThat;

import io.belac.larajava.foundation.Application;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/// Keeps the framework ready for value classes: see [ValueBased].
class ValueBasedContractTest {

  private static List<Class<?>> frameworkClasses() throws Exception {
    Path root = Path.of(Application.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    assertThat(root).as("core classes are read from a directory").isDirectory();
    List<Class<?>> out = new ArrayList<>();
    try (Stream<Path> files = Files.walk(root.resolve("io/belac/larajava"))) {
      for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".class"))::iterator) {
        String name = root.relativize(p).toString().replace('/', '.').replace('\\', '.');
        name = name.substring(0, name.length() - ".class".length());
        if (!name.endsWith("package-info")) {
          out.add(Class.forName(name, false, Application.class.getClassLoader()));
        }
      }
    }
    return out;
  }

  @Test
  void everyRecordIsMarkedValueBased() throws Exception {
    List<Class<?>> classes = frameworkClasses();
    assertThat(classes).hasSizeGreaterThan(40);
    assertThat(classes)
        .filteredOn(Class::isRecord)
        .isNotEmpty()
        .allSatisfy(c -> assertThat(c.isAnnotationPresent(ValueBased.class))
            .as("%s is a record, so it carries @ValueBased", c.getName())
            .isTrue());
  }

  @Test
  void valueBasedTypesAreFinalWithFinalFields() throws Exception {
    for (Class<?> c : frameworkClasses()) {
      if (!c.isAnnotationPresent(ValueBased.class)) {
        continue;
      }
      assertThat(Modifier.isFinal(c.getModifiers())).as("%s is final", c.getName()).isTrue();
      for (Field f : c.getDeclaredFields()) {
        if (!Modifier.isStatic(f.getModifiers())) {
          assertThat(Modifier.isFinal(f.getModifiers()))
              .as("%s.%s is final", c.getName(), f.getName())
              .isTrue();
        }
      }
    }
  }

  @Test
  void equalValuesAreEqualWhateverTheirIdentity() {
    assertThat(new io.belac.larajava.http.Header("A", "1"))
        .isEqualTo(new io.belac.larajava.http.Header("A", "1"))
        .hasSameHashCodeAs(new io.belac.larajava.http.Header("A", "1"));
  }
}
