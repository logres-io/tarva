package io.belac.larajava.http;

import io.belac.larajava.ValueBased;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// A rendered HTML view body carrying the view's name and direct data for test assertions.
@ValueBased
public record ViewBody(byte[] content, String viewName, Map<String, @Nullable Object> data)
    implements ResponseBody {

  @Override
  public int length() {
    return content.length;
  }
}
