package dev.seroni.testing;

import dev.seroni.broadcast.BroadcastFake;
import dev.seroni.event.EventFake;
import dev.seroni.feature.FeatureFake;
import dev.seroni.foundation.Application;
import dev.seroni.foundation.ServiceKey;
import dev.seroni.foundation.ServiceSwap;
import dev.seroni.httpclient.HttpFake;
import dev.seroni.mail.MailFake;
import dev.seroni.notification.NotificationFake;
import dev.seroni.oauth.OAuthFake;
import dev.seroni.process.ProcessFake;
import dev.seroni.queue.QueueFake;
import dev.seroni.storage.StorageFake;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/// Unified Laravel-style test harness wrapping an [Application], [MutableClock], [TestClient],
/// service swapping, and every framework fake with automatic cleanup on [#close()].
public final class TestHarness implements AutoCloseable {

  private final Application app;
  private final MutableClock clock;
  private final TestClient client;
  private final List<AutoCloseable> closables = new ArrayList<>();

  private TestHarness(Application app, MutableClock clock) {
    this.app = app;
    this.clock = clock;
    this.client = TestClient.of(app);
  }

  public static TestHarness of(Application app, MutableClock clock) {
    return new TestHarness(app, clock);
  }

  public Application app() {
    return app;
  }

  public MutableClock clock() {
    return clock;
  }

  public TestClient http() {
    return client;
  }

  public TestHarness travel(Duration by) {
    clock.travel(by);
    return this;
  }

  public TestHarness travelTo(Instant instant) {
    clock.travelTo(instant);
    return this;
  }

  public TestHarness travelBack() {
    clock.travelBack();
    return this;
  }

  public <S> ServiceSwap swap(ServiceKey<S> key, S replacement) {
    ServiceSwap swap = app.swap(key, replacement);
    closables.add(swap);
    return swap;
  }

  public HttpFake fakeHttp() {
    return HttpFake.on(app);
  }

  public QueueFake fakeQueue() {
    QueueFake fake = QueueFake.on(app);
    closables.add(fake);
    return fake;
  }

  public MailFake fakeMail() {
    MailFake fake = MailFake.on(app);
    closables.add(fake);
    return fake;
  }

  public EventFake fakeEvents() {
    EventFake fake = EventFake.on(app);
    closables.add(fake);
    return fake;
  }

  public StorageFake fakeStorage() {
    StorageFake fake = StorageFake.on(app);
    closables.add(fake);
    return fake;
  }

  public NotificationFake fakeNotifications() {
    NotificationFake fake = NotificationFake.on(app);
    closables.add(fake);
    return fake;
  }

  public BroadcastFake fakeBroadcast() {
    BroadcastFake fake = BroadcastFake.on(app);
    closables.add(fake);
    return fake;
  }

  public FeatureFake fakeFeatures() {
    FeatureFake fake = FeatureFake.on(app);
    closables.add(fake);
    return fake;
  }

  public OAuthFake fakeOAuth() {
    OAuthFake fake = OAuthFake.on(app);
    closables.add(fake);
    return fake;
  }

  public ProcessFake fakeProcesses() {
    return ProcessFake.on(app);
  }

  @Override
  public void close() {
    for (int i = closables.size() - 1; i >= 0; i--) {
      try {
        closables.get(i).close();
      } catch (Exception ignored) {
      }
    }
    app.close();
  }
}
