package dev.seroni.foundation;

import dev.seroni.broadcast.BroadcastManager;
import dev.seroni.cache.CacheManager;
import dev.seroni.concurrent.Threads;
import dev.seroni.config.Config;
import dev.seroni.event.EventDispatcher;
import dev.seroni.feature.FeatureManager;
import dev.seroni.httpclient.HttpClientService;
import dev.seroni.lang.Translator;
import dev.seroni.mail.MailManager;
import dev.seroni.notification.NotificationManager;
import dev.seroni.oauth.OAuthManager;
import dev.seroni.process.ProcessService;
import dev.seroni.provider.ServiceProvider;
import dev.seroni.queue.QueueManager;
import dev.seroni.rate.RateLimiter;
import dev.seroni.routing.MiddlewareRegistry;
import dev.seroni.routing.RouteTable;
import dev.seroni.routing.Router;
import dev.seroni.schedule.Schedule;
import dev.seroni.server.HttpServerFactory;
import dev.seroni.storage.StorageManager;
import dev.seroni.telemetry.Tracer;
import dev.seroni.vite.Vite;
import dev.seroni.workflow.WorkflowEngine;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/// Configures an [Application], like Laravel's `bootstrap/app.php`. Each `with…` call may be
/// repeated; routes and middleware add up.
public final class ApplicationBuilder {

  private final Config config;
  private final List<ServiceRegistration<?>> services = new ArrayList<>();
  private final List<ServiceProvider> providers = new ArrayList<>();
  private final MiddlewareRegistry middleware = new MiddlewareRegistry();
  private final Router router = new Router();
  private InstantSource clock = InstantSource.system();
  private @Nullable Threads threads;
  private ExceptionHandler exceptions = new DefaultExceptionHandler();
  private @Nullable HttpServerFactory server;

  ApplicationBuilder(Config config) {
    this.config = config;
  }

  public Config config() {
    return config;
  }

  /// Builds a set of services once at boot and binds it for every request, command and task.
  /// Factories run in registration order and can read earlier services from the context.
  public <S> ApplicationBuilder withServices(ServiceKey<S> key, Function<BootContext, S> factory) {
    services.add(new ServiceRegistration<>(key, factory));
    return this;
  }

  public ApplicationBuilder withMiddleware(Consumer<MiddlewareRegistry> configure) {
    configure.accept(middleware);
    return this;
  }

  public ApplicationBuilder withRouting(Consumer<Router> routes) {
    routes.accept(router);
    return this;
  }

  public ApplicationBuilder withExceptionHandler(ExceptionHandler handler) {
    this.exceptions = handler;
    return this;
  }

  /// Configures exception reporting (`reportable`), ignoring (`dontReport`), custom rendering
  /// (`renderable`), and custom error views (`errorView`), as Laravel's `withExceptions`.
  public ApplicationBuilder withExceptions(Consumer<ExceptionConfiguration> configure) {
    ExceptionConfiguration cfg = new ExceptionConfiguration();
    configure.accept(cfg);
    this.exceptions = new DefaultExceptionHandler(cfg);
    return this;
  }

  /// The clock the app and its services read; tests pass a mutable one.
  public ApplicationBuilder withClock(InstantSource source) {
    this.clock = source;
    return this;
  }

  /// The thread pools; by default `THREADS_CPU` CPU threads (default: one per core).
  public ApplicationBuilder withThreads(Threads pools) {
    this.threads = pools;
    return this;
  }

  public ApplicationBuilder withServer(HttpServerFactory factory) {
    this.server = factory;
    return this;
  }

  /// Registers a modular [ServiceProvider]: calls `register(this)` immediately and schedules
  /// `boot(app)` to run once all services are initialized.
  public ApplicationBuilder withProvider(ServiceProvider provider) {
    providers.add(provider);
    provider.register(this);
    return this;
  }

  public ApplicationBuilder withProviders(ServiceProvider... list) {
    for (ServiceProvider p : list) {
      withProvider(p);
    }
    return this;
  }

  /// Builds services, compiles routes and middleware, and returns the app. Fails on unknown
  /// middleware, duplicate routes or names, and failing service factories.
  public Application build() {
    Threads pools = threads;
    if (pools == null) {
      pools = Threads.create(
          config.integer("threads.cpu", Runtime.getRuntime().availableProcessors()));
    }
    try {
      BootContext context = new BootContext(config, clock, pools);
      List<ServiceBinding<?>> bindings = new ArrayList<>(services.size() + 10);
      boolean hasRateLimiter = false;
      boolean hasHttpClient = false;
      boolean hasProcess = false;
      boolean hasCache = false;
      boolean hasEvents = false;
      boolean hasQueue = false;
      boolean hasSchedule = false;
      boolean hasMail = false;
      boolean hasNotifications = false;
      boolean hasStorage = false;
      boolean hasVite = false;
      boolean hasBroadcast = false;
      boolean hasFeatures = false;
      boolean hasOAuth = false;
      boolean hasTracer = false;
      boolean hasTranslator = false;
      boolean hasWorkflows = false;
      for (ServiceRegistration<?> s : services) {
        if (s.key() == RateLimiter.KEY) {
          hasRateLimiter = true;
        } else if (s.key() == HttpClientService.KEY) {
          hasHttpClient = true;
        } else if (s.key() == ProcessService.KEY) {
          hasProcess = true;
        } else if (s.key() == CacheManager.KEY) {
          hasCache = true;
        } else if (s.key() == EventDispatcher.KEY) {
          hasEvents = true;
        } else if (s.key() == QueueManager.KEY) {
          hasQueue = true;
        } else if (s.key() == Schedule.KEY) {
          hasSchedule = true;
        } else if (s.key() == MailManager.KEY) {
          hasMail = true;
        } else if (s.key() == NotificationManager.KEY) {
          hasNotifications = true;
        } else if (s.key() == StorageManager.KEY) {
          hasStorage = true;
        } else if (s.key() == Vite.KEY) {
          hasVite = true;
        } else if (s.key() == BroadcastManager.KEY) {
          hasBroadcast = true;
        } else if (s.key() == FeatureManager.KEY) {
          hasFeatures = true;
        } else if (s.key() == OAuthManager.KEY) {
          hasOAuth = true;
        } else if (s.key() == Tracer.KEY) {
          hasTracer = true;
        } else if (s.key() == Translator.KEY) {
          hasTranslator = true;
        } else if (s.key() == WorkflowEngine.KEY) {
          hasWorkflows = true;
        }
        bindings.add(s.build(context));
      }
      if (!hasRateLimiter) {
        bindings.add(new ServiceRegistration<>(RateLimiter.KEY, RateLimiter::boot).build(context));
      }
      if (!hasHttpClient) {
        bindings.add(
            new ServiceRegistration<>(HttpClientService.KEY, HttpClientService::boot)
                .build(context));
      }
      if (!hasProcess) {
        bindings.add(
            new ServiceRegistration<>(ProcessService.KEY, ProcessService::boot).build(context));
      }
      if (!hasCache) {
        bindings.add(
            new ServiceRegistration<>(CacheManager.KEY, CacheManager::boot).build(context));
      }
      if (!hasEvents) {
        bindings.add(
            new ServiceRegistration<>(EventDispatcher.KEY, EventDispatcher::boot).build(context));
      }
      if (!hasQueue) {
        bindings.add(
            new ServiceRegistration<>(QueueManager.KEY, QueueManager::boot).build(context));
      }
      if (!hasSchedule) {
        bindings.add(
            new ServiceRegistration<>(Schedule.KEY, Schedule::boot).build(context));
      }
      if (!hasMail) {
        bindings.add(
            new ServiceRegistration<>(MailManager.KEY, MailManager::boot).build(context));
      }
      if (!hasNotifications) {
        bindings.add(
            new ServiceRegistration<>(NotificationManager.KEY, NotificationManager::boot)
                .build(context));
      }
      if (!hasStorage) {
        bindings.add(
            new ServiceRegistration<>(StorageManager.KEY, StorageManager::boot).build(context));
      }
      if (!hasVite) {
        bindings.add(new ServiceRegistration<>(Vite.KEY, Vite::boot).build(context));
      }
      if (!hasBroadcast) {
        bindings.add(
            new ServiceRegistration<>(BroadcastManager.KEY, BroadcastManager::boot).build(context));
      }
      if (!hasFeatures) {
        bindings.add(
            new ServiceRegistration<>(FeatureManager.KEY, FeatureManager::boot).build(context));
      }
      if (!hasOAuth) {
        bindings.add(
            new ServiceRegistration<>(OAuthManager.KEY, OAuthManager::boot).build(context));
      }
      if (!hasTracer) {
        bindings.add(new ServiceRegistration<>(Tracer.KEY, Tracer::boot).build(context));
      }
      if (!hasTranslator) {
        bindings.add(new ServiceRegistration<>(Translator.KEY, Translator::boot).build(context));
      }
      if (!hasWorkflows) {
        bindings.add(
            new ServiceRegistration<>(WorkflowEngine.KEY, WorkflowEngine::boot).build(context));
      }
      ErrorBoundary boundary = new ErrorBoundary(exceptions, config.debug());
      RouteTable table = router.compile(middleware, boundary);
      Application app =
          new Application(
              config,
              clock,
              pools,
              table,
              middleware.global(),
              bindings,
              boundary,
              server,
              context.closers());
      if (!providers.isEmpty()) {
        app.run(
            () -> {
              for (ServiceProvider provider : providers) {
                provider.boot(app);
              }
            });
      }
      return app;
    } catch (RuntimeException e) {
      pools.close();
      throw e;
    }
  }
}
