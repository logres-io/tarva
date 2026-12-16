package dev.tarva.testing;

import dev.tarva.broadcast.BroadcastFake;
import dev.tarva.event.EventFake;
import dev.tarva.feature.FeatureFake;
import dev.tarva.foundation.Application;
import dev.tarva.foundation.ServiceKey;
import dev.tarva.foundation.ServiceSwap;
import dev.tarva.httpclient.HttpFake;
import dev.tarva.mail.MailFake;
import dev.tarva.notification.NotificationFake;
import dev.tarva.oauth.OAuthFake;
import dev.tarva.oidc.OidcFake;
import dev.tarva.process.ProcessFake;
import dev.tarva.queue.QueueFake;
import dev.tarva.storage.StorageFake;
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
    HttpFake fake = HttpFake.on(app);
    closables.add(() -> HttpFake.reset(app));
    return fake;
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

  public OidcFake fakeOidc() {
    OidcFake fake = OidcFake.on(app);
    closables.add(fake);
    return fake;
  }

  public ProcessFake fakeProcesses() {
    ProcessFake fake = ProcessFake.on(app);
    closables.add(() -> ProcessFake.reset(app));
    return fake;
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
