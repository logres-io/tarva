package io.belac.larajava.notification;

import io.belac.larajava.ValueBased;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Slack incoming-webhook payload returned by [Notification#toSlack(Notifiable)].
@ValueBased
public record SlackMessage(
    String text,
    @Nullable String channel,
    @Nullable String username,
    @Nullable String iconEmoji,
    List<Map<String, Object>> blocks) {

  public SlackMessage {
    blocks = List.copyOf(blocks);
  }

  public static SlackMessage of(String text) {
    return new SlackMessage(text, null, null, null, List.of());
  }

  public SlackMessage toChannel(String channel) {
    return new SlackMessage(text, channel, username, iconEmoji, blocks);
  }

  public SlackMessage asUser(String username) {
    return new SlackMessage(text, channel, username, iconEmoji, blocks);
  }

  public SlackMessage withIconEmoji(String iconEmoji) {
    return new SlackMessage(text, channel, username, iconEmoji, blocks);
  }

  public SlackMessage withBlocks(List<Map<String, Object>> blocks) {
    return new SlackMessage(text, channel, username, iconEmoji, blocks);
  }
}
