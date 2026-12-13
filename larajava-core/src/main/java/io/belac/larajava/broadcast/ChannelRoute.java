package io.belac.larajava.broadcast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/// Compiled channel authorization pattern such as `orders.{orderId}` or `chat.{room}`.
final class ChannelRoute {

  private final String pattern;
  private final Pattern regex;
  private final List<String> paramNames;
  private final ChannelAuthorizer authorizer;

  ChannelRoute(String pattern, ChannelAuthorizer authorizer) {
    this.pattern = pattern;
    this.authorizer = authorizer;
    List<String> names = new ArrayList<>();
    StringBuilder re = new StringBuilder("^");
    int i = 0;
    while (i < pattern.length()) {
      char c = pattern.charAt(i);
      if (c == '{') {
        int end = pattern.indexOf('}', i + 1);
        if (end < 0) {
          throw new IllegalArgumentException("unclosed '{' in channel pattern: " + pattern);
        }
        String name = pattern.substring(i + 1, end);
        names.add(name);
        re.append("([^.]+)");
        i = end + 1;
      } else {
        if ("\\^$.|?*+()[]".indexOf(c) >= 0) {
          re.append('\\');
        }
        re.append(c);
        i++;
      }
    }
    re.append('$');
    this.regex = Pattern.compile(re.toString());
    this.paramNames = List.copyOf(names);
  }

  @Nullable Map<String, String> match(String channelName) {
    Matcher m = regex.matcher(channelName);
    if (!m.matches()) {
      return null;
    }
    if (paramNames.isEmpty()) {
      return Map.of();
    }
    Map<String, String> params = new LinkedHashMap<>(paramNames.size() * 2);
    for (int i = 0; i < paramNames.size(); i++) {
      params.put(paramNames.get(i), m.group(i + 1));
    }
    return params;
  }

  ChannelAuthorizer authorizer() {
    return authorizer;
  }

  String pattern() {
    return pattern;
  }
}
