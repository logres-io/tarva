package io.belac.larajava.broadcast;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/// Broadcaster that logs channel/event metadata without sending over a network.
public final class LogBroadcaster implements Broadcaster {

  private static final Logger LOG = LoggerFactory.getLogger(LogBroadcaster.class);

  @Override
  public void publish(BroadcastMessage message) {
    LOG.atInfo()
        .setMessage("broadcast event")
        .addKeyValue("event", message.event())
        .addKeyValue("channels", String.join(",", message.channels()))
        .log();
  }
}
