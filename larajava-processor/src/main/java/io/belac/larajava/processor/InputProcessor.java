package io.belac.larajava.processor;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

/// Writes `<Name>_` for each `@Input` record: an `InputMeta` implementation in plain source,
/// next to the record, with the field-name constants and the binder. Problems are compile
/// errors on the offending component.
///
/// A record whose component types do not resolve yet (they may be generated in this round)
/// waits for the next round; javac reports the types that never resolve.
public final class InputProcessor extends AbstractProcessor {

  /// Inputs waiting for a later round, by qualified name.
  private final List<String> deferred = new ArrayList<>();
  /// Input records and generated metadata types collected across rounds for GraalVM metadata.
  private final List<String> nativeTypes = new ArrayList<>();

  public InputProcessor() {}

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Names.INPUT, Names.QUERY_INPUT);
  }

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
    Set<Element> inputs = new LinkedHashSet<>();
    for (String name : deferred) {
      TypeElement type = processingEnv.getElementUtils().getTypeElement(name);
      if (type != null) {
        inputs.add(type);
      }
    }
    deferred.clear();
    TypeElement input = processingEnv.getElementUtils().getTypeElement(Names.INPUT);
    if (input != null) {
      inputs.addAll(round.getElementsAnnotatedWith(input));
    }
    TypeElement queryInput = processingEnv.getElementUtils().getTypeElement(Names.QUERY_INPUT);
    if (queryInput != null) {
      inputs.addAll(round.getElementsAnnotatedWith(queryInput));
    }
    if (round.processingOver()) {
      NativeMetadataWriter.writeReflectConfig(
          processingEnv,
          "META-INF/native-image/larajava-inputs/reflect-config.json",
          nativeTypes);
      return false;
    }
    InputReader reader = new InputReader(processingEnv);
    for (Element element : inputs) {
      if (element instanceof TypeElement type && TypeChecks.hasUnresolvedTypes(type)) {
        deferred.add(type.getQualifiedName().toString());
        continue;
      }
      InputSpec spec = reader.read(element);
      if (spec != null) {
        write(spec);
      }
    }
    return true;
  }

  private void write(InputSpec spec) {
    String name = InputWriter.qualified(spec, InputWriter.className(spec));
    try (Writer w = processingEnv.getFiler().createSourceFile(name, spec.type).openWriter()) {
      w.write(InputWriter.write(spec));
      nativeTypes.add(spec.type.getQualifiedName().toString());
      nativeTypes.add(name);
    } catch (IOException e) {
      processingEnv.getMessager().printMessage(
          Diagnostic.Kind.ERROR, "cannot write " + name + ": " + e.getMessage(), spec.type);
    }
  }
}
