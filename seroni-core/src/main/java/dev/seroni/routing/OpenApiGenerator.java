package dev.seroni.routing;

import dev.seroni.foundation.Application;
import dev.seroni.http.Handler;
import dev.seroni.http.Method;
import dev.seroni.http.Response;
import dev.seroni.json.Json;
import dev.seroni.validation.FieldType;
import dev.seroni.validation.InputField;
import dev.seroni.validation.InputMeta;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/// Generates an OpenAPI 3.1.0 specification from compiled Seroni routes and optional `@Input`
/// metadata (zero runtime reflection).
public final class OpenApiGenerator {

  private static final Pattern PARAM_PATTERN = Pattern.compile("\\{([A-Za-z0-9_]+)(?:\\?)?\\}");

  private final String title;
  private final String version;
  private final List<InputMeta<?>> inputSchemas = new ArrayList<>();

  private OpenApiGenerator(String title, String version) {
    this.title = title;
    this.version = version;
  }

  public static OpenApiGenerator create(String title, String version) {
    return new OpenApiGenerator(title, version);
  }

  /// Registers a compiled `@Input` / `@QueryInput` record schema under `components.schemas`.
  public OpenApiGenerator withInputSchema(InputMeta<?> meta) {
    inputSchemas.add(meta);
    return this;
  }

  /// Builds the OpenAPI 3.1.0 document as a serializable map.
  public Map<String, Object> build(RouteTable routes) {
    Map<String, Object> doc = new LinkedHashMap<>();
    doc.put("openapi", "3.1.0");
    doc.put("info", Map.of("title", title, "version", version));

    Map<String, Map<String, Object>> paths = new LinkedHashMap<>();
    for (Route route : routes.routes()) {
      String openApiPath = route.uri().replace("?}", "}");
      Map<String, Object> pathItem = paths.computeIfAbsent(openApiPath, k -> new LinkedHashMap<>());
      List<Map<String, Object>> pathParams = extractParameters(route.uri());
      boolean protectedRoute = isProtected(route.middleware());

      for (Method method : route.methods()) {
        if (method == Method.HEAD) {
          continue;
        }
        String lower = method.name().toLowerCase(Locale.ROOT);
        Map<String, Object> op = new LinkedHashMap<>();
        if (route.name() != null && !route.name().isBlank()) {
          op.put("operationId", route.name());
        }
        if (!pathParams.isEmpty()) {
          op.put("parameters", pathParams);
        }
        if (protectedRoute) {
          op.put("security", List.of(Map.of("bearerAuth", List.of())));
        }
        op.put("responses", Map.of("200", Map.of("description", "Success")));
        pathItem.put(lower, op);
      }
    }
    doc.put("paths", paths);

    Map<String, Object> components = new LinkedHashMap<>();
    components.put(
        "securitySchemes",
        Map.of("bearerAuth", Map.of("type", "http", "scheme", "bearer")));
    if (!inputSchemas.isEmpty()) {
      Map<String, Object> schemas = new LinkedHashMap<>();
      for (InputMeta<?> meta : inputSchemas) {
        schemas.put(meta.type().getSimpleName(), toJsonSchema(meta));
      }
      components.put("schemas", schemas);
    }
    doc.put("components", components);
    return doc;
  }

  /// Serializes the OpenAPI 3.1.0 document as JSON string.
  public String toJson(RouteTable routes) {
    return Json.string(build(routes));
  }

  /// Returns a route handler serving this OpenAPI 3.1.0 document as `application/json`.
  public Handler handler(Application app) {
    return req -> Response.json(build(app.routes()));
  }

  private static List<Map<String, Object>> extractParameters(String uri) {
    List<Map<String, Object>> list = new ArrayList<>();
    Matcher m = PARAM_PATTERN.matcher(uri);
    while (m.find()) {
      boolean optional = m.group(0).endsWith("?}");
      Map<String, Object> param = new LinkedHashMap<>();
      param.put("name", m.group(1));
      param.put("in", "path");
      param.put("required", !optional);
      param.put("schema", Map.of("type", "string"));
      list.add(param);
    }
    return list;
  }

  private static boolean isProtected(List<String> middleware) {
    for (String mw : middleware) {
      String lower = mw.toLowerCase(Locale.ROOT);
      if (lower.contains("auth") || lower.contains("passport") || lower.contains("token")) {
        return true;
      }
    }
    return false;
  }

  private static Map<String, Object> toJsonSchema(InputMeta<?> meta) {
    Map<String, Object> props = new LinkedHashMap<>();
    List<String> required = new ArrayList<>();
    for (InputField field : meta.fields()) {
      props.put(field.name(), Map.of("type", jsonSchemaType(field.type())));
      if (!field.nullable() && !field.sometimes()) {
        required.add(field.name());
      }
    }
    Map<String, Object> schema = new LinkedHashMap<>();
    schema.put("type", "object");
    schema.put("properties", props);
    if (!required.isEmpty()) {
      schema.put("required", required);
    }
    return schema;
  }

  private static String jsonSchemaType(FieldType type) {
    return switch (type) {
      case INTEGER -> "integer";
      case NUMBER -> "number";
      case BOOLEAN -> "boolean";
      case LIST -> "array";
      case INPUT -> "object";
      default -> "string";
    };
  }
}
