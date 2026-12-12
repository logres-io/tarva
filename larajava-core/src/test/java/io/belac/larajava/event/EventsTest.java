package io.belac.larajava.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.belac.larajava.config.Env;
import io.belac.larajava.foundation.Application;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class EventsTest {

  @Test
  void dispatchesConcreteInterfaceAndWildcardListenersInOrderAndStopsOnFailure() {
    List<String> log = new ArrayList<>();
    Application app = Application.configure(Env.of(Map.of()))
        .withServices(
            EventDispatcher.KEY,
            EventDispatcher.builder()
                .listen(OrderPlacedEvent.class, e -> log.add("concrete:" + e.orderId()))
                .listen(TestAuditable.class, e -> log.add("audit:" + e.auditLabel()))
                .listen(Object.class, e -> log.add("any:" + e.getClass().getSimpleName()))
                .boot())
        .build();

    try (app) {
      app.run(() -> Events.dispatch(new OrderPlacedEvent(42, 1500)));
      assertThat(log).containsExactly(
          "concrete:42", "audit:order:42", "any:OrderPlacedEvent");
    }

    List<String> failLog = new ArrayList<>();
    Application failApp = Application.configure(Env.of(Map.of()))
        .withServices(
            EventDispatcher.KEY,
            EventDispatcher.builder()
                .listen(OrderPlacedEvent.class, e -> {
                  failLog.add("first");
                  throw new IllegalStateException("boom");
                })
                .listen(OrderPlacedEvent.class, e -> failLog.add("second"))
                .boot())
        .build();

    try (failApp) {
      assertThatThrownBy(() -> failApp.run(() -> Events.dispatch(new OrderPlacedEvent(1, 100))))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("boom");
      assertThat(failLog).containsExactly("first");
    }
  }

  @Test
  void dispatchInBackgroundRunsOnVirtualThreadWithAppBound() throws Exception {
    CountDownLatch done = new CountDownLatch(1);
    CopyOnWriteArrayList<Boolean> wasVirtual = new CopyOnWriteArrayList<>();

    Application app = Application.configure(Env.of(Map.of()))
        .withServices(
            EventDispatcher.KEY,
            EventDispatcher.builder()
                .listen(OrderPlacedEvent.class, e -> {
                  wasVirtual.add(Thread.currentThread().isVirtual());
                  done.countDown();
                })
                .boot())
        .build();

    try (app) {
      app.run(() -> Events.dispatchInBackground(new OrderPlacedEvent(9, 500)));
      assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(wasVirtual).containsExactly(true);
    }
  }

  @Test
  void eventFakeSupportsAllOnlyAndExceptAndRestoresOnClose() {
    List<String> realCalls = new ArrayList<>();
    Application app = Application.configure(Env.of(Map.of()))
        .withServices(
            EventDispatcher.KEY,
            EventDispatcher.builder()
                .listen(OrderPlacedEvent.class, e -> realCalls.add("order:" + e.orderId()))
                .listen(StockReservedEvent.class, e -> realCalls.add("stock:" + e.orderId()))
                .boot())
        .build();

    try (app) {
      try (EventFake fake = EventFake.on(app)) {
        fake.assertNothingDispatched();
        app.run(() -> {
          Events.dispatch(new OrderPlacedEvent(1, 100));
          Events.dispatch(new OrderPlacedEvent(2, 200));
        });
        assertThat(realCalls).isEmpty();
        fake.assertDispatched(OrderPlacedEvent.class);
        fake.assertDispatched(OrderPlacedEvent.class, e -> e.totalCents() == 200);
        fake.assertDispatchedTimes(OrderPlacedEvent.class, 2);
        fake.assertNotDispatched(StockReservedEvent.class);
        fake.assertNotDispatched(OrderPlacedEvent.class, e -> e.totalCents() == 999);
      }

      // After close, real listeners run again
      app.run(() -> Events.dispatch(new OrderPlacedEvent(3, 300)));
      assertThat(realCalls).containsExactly("order:3");

      // EventFake.only fakes only specified type
      try (EventFake fake = EventFake.only(app, OrderPlacedEvent.class)) {
        app.run(() -> {
          Events.dispatch(new OrderPlacedEvent(4, 400));
          Events.dispatch(new StockReservedEvent(4));
        });
        fake.assertDispatchedTimes(OrderPlacedEvent.class, 1);
        fake.assertNotDispatched(StockReservedEvent.class);
        assertThat(realCalls).containsExactly("order:3", "stock:4");
      }

      // EventFake.except fakes everything except specified type
      try (EventFake fake = EventFake.except(app, StockReservedEvent.class)) {
        app.run(() -> {
          Events.dispatch(new OrderPlacedEvent(5, 500));
          Events.dispatch(new StockReservedEvent(5));
        });
        fake.assertDispatchedTimes(OrderPlacedEvent.class, 1);
        fake.assertNotDispatched(StockReservedEvent.class);
        assertThat(realCalls).containsExactly("order:3", "stock:4", "stock:5");
      }
    }
  }
}
