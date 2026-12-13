package io.belac.larajava.processor;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

/// Writes `<Name>_` for each `@Model` record: a `ModelMeta` implementation in plain source,
/// next to the record. Problems are compile errors on the offending component.
///
/// A record whose component types do not resolve yet (they may be generated in this round)
/// waits for the next round; javac reports the types that never resolve.
public final class ModelProcessor extends AbstractProcessor {

  /// Models waiting for a later round, by qualified name.
  private final List<String> deferred = new ArrayList<>();
  /// Model records and generated metadata types collected across rounds for GraalVM metadata.
  private final List<String> nativeTypes = new ArrayList<>();

  public ModelProcessor() {}

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Names.MODEL);
  }

  @Override
  public SourceVersion getSupportedSourceVersion() {
    return SourceVersion.latestSupported();
  }

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
    List<Element> models = new ArrayList<>();
    for (String name : deferred) {
      TypeElement type = processingEnv.getElementUtils().getTypeElement(name);
      if (type != null) {
        models.add(type);
      }
    }
    deferred.clear();
    TypeElement model = processingEnv.getElementUtils().getTypeElement(Names.MODEL);
    if (model != null) {
      models.addAll(round.getElementsAnnotatedWith(model));
    }
    if (round.processingOver()) {
      NativeMetadataWriter.writeReflectConfig(
          processingEnv,
          "META-INF/native-image/larajava-models/reflect-config.json",
          nativeTypes);
      return false;
    }
    ModelReader reader = new ModelReader(processingEnv);
    for (Element element : models) {
      if (element instanceof TypeElement type && TypeChecks.hasUnresolvedTypes(type)) {
        deferred.add(type.getQualifiedName().toString());
        continue;
      }
      ModelSpec spec = reader.read(element);
      if (spec != null) {
        write(spec);
      }
    }
    return true;
  }

  /// Writes `<Name>_` and `<Name>_Rows`.
  private void write(ModelSpec spec) {
    String metaName = MetaWriter.qualified(spec, MetaWriter.className(spec));
    String rowsName = MetaWriter.qualified(spec, MetaWriter.rowsClassName(spec));
    write(spec, metaName, MetaWriter.write(spec));
    write(spec, rowsName, MetaWriter.writeRows(spec));
    nativeTypes.add(spec.type.getQualifiedName().toString());
    nativeTypes.add(metaName);
    nativeTypes.add(rowsName);
  }

  private void write(ModelSpec spec, String name, String source) {
    try (Writer w = processingEnv.getFiler().createSourceFile(name, spec.type).openWriter()) {
      w.write(source);
    } catch (IOException e) {
      processingEnv.getMessager().printMessage(
          Diagnostic.Kind.ERROR, "cannot write " + name + ": " + e.getMessage(), spec.type);
    }
  }
}
