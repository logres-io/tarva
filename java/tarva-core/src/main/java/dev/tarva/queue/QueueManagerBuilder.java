package dev.tarva.queue;

import dev.tarva.aws.AwsCredentials;
import dev.tarva.config.Config;
import dev.tarva.foundation.BootContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/// Fluent builder for configuring [QueueManager] drivers and job registrations at boot.
public final class QueueManagerBuilder {

  private final List<JobRegistration<?>> jobs = new ArrayList<>();
  private final Map<String, Function<BootContext, QueueDriver>> drivers = new LinkedHashMap<>();
  private @Nullable Function<BootContext, BatchRepository> batchRepositoryFactory;
  private @Nullable Function<BootContext, QueueDriver> sqsFailedJobs;
  private @Nullable String defaultConnection;
  private @Nullable String defaultQueue;
  private @Nullable Boolean afterCommit;

  QueueManagerBuilder() {}

  /// Registers a named [QueueDriver] factory (for example `"database"` or `"redis"`).
  public QueueManagerBuilder driver(String name, Function<BootContext, QueueDriver> factory) {
    drivers.put(name, factory);
    return this;
  }

  /// Configures a custom [BatchRepository] factory (for example `DatabaseQueue::batches`).
  public QueueManagerBuilder batchRepository(Function<BootContext, BatchRepository> factory) {
    this.batchRepositoryFactory = factory;
    return this;
  }

  /// Configures a fixed [BatchRepository] instance.
  public QueueManagerBuilder batchRepository(BatchRepository repository) {
    this.batchRepositoryFactory = ctx -> repository;
    return this;
  }

  /// Keeps the failed jobs of the `sqs` connection with this driver: see
  /// [SqsQueueDriver#failedJobsIn(QueueDriver)].
  public QueueManagerBuilder sqsFailedJobs(Function<BootContext, QueueDriver> factory) {
    this.sqsFailedJobs = factory;
    return this;
  }

  /// Registers a job payload type with default options (`tries=3`, `backoff=none`, default queue).
  public <P> QueueManagerBuilder handle(Class<P> payloadType, JobHandler<P> handler) {
    JobDefinitionBuilder<P> builder = new JobDefinitionBuilder<>(payloadType);
    builder.handle(handler);
    jobs.add(builder.build());
    return this;
  }

  /// Registers a job payload type with full fluent configuration.
  public <P> QueueManagerBuilder job(
      Class<P> payloadType, Consumer<JobDefinitionBuilder<P>> configure) {
    JobDefinitionBuilder<P> builder = new JobDefinitionBuilder<>(payloadType);
    configure.accept(builder);
    jobs.add(builder.build());
    return this;
  }

  /// Overrides `QUEUE_CONNECTION` (default `"sync"`).
  public QueueManagerBuilder defaultConnection(String connection) {
    this.defaultConnection = connection;
    return this;
  }

  /// Overrides `QUEUE_DEFAULT` (default `"default"`).
  public QueueManagerBuilder defaultQueue(String queue) {
    this.defaultQueue = queue;
    return this;
  }

  /// Overrides `QUEUE_AFTER_COMMIT` (default `true`).
  public QueueManagerBuilder afterCommit(boolean enabled) {
    this.afterCommit = enabled;
    return this;
  }

  /// Returns a [BootContext] factory suitable for `ApplicationBuilder.withServices(QueueManager.KEY, ...)`.
  public Function<BootContext, QueueManager> boot() {
    List<JobRegistration<?>> snapshotJobs = List.copyOf(jobs);
    Map<String, Function<BootContext, QueueDriver>> snapshotDrivers = Map.copyOf(drivers);
    Function<BootContext, BatchRepository> snapshotBatchRepo = batchRepositoryFactory;
    Function<BootContext, QueueDriver> snapshotSqsFailedJobs = sqsFailedJobs;
    String connOverride = defaultConnection;
    String queueOverride = defaultQueue;
    Boolean afterCommitOverride = afterCommit;
    return ctx -> {
      Config cfg = ctx.config();
      String conn = connOverride != null ? connOverride : cfg.string("queue.connection", "sync");
      String queue = queueOverride != null ? queueOverride : cfg.string("queue.default", "default");
      boolean after =
          afterCommitOverride != null
              ? afterCommitOverride
              : cfg.bool("queue.after_commit", true);
      QueueManager manager = new QueueManager(conn, queue, after, ctx.clock());
      manager.registerDriver("sync", SyncQueueDriver.INSTANCE);
      manager.registerDriver("memory", new MemoryQueueDriver(ctx.clock()));
      manager.registerDriver("discard", DiscardQueueDriver.INSTANCE);
      manager.registerDriver("null", DiscardQueueDriver.INSTANCE);
      AwsCredentials aws = AwsCredentials.fromConfig(cfg);
      String sqsPrefix = cfg.string("sqs.prefix", "");
      if (aws != null && !sqsPrefix.isEmpty()) {
        String sqsEndpoint = cfg.string("sqs.endpoint", "");
        int waitTime = cfg.integer("sqs.wait_time_seconds", 20);
        SqsQueueDriver sqs =
            sqsEndpoint.isEmpty()
                ? new SqsQueueDriver(
                    aws,
                    "https://sqs." + aws.region() + ".amazonaws.com",
                    sqsPrefix,
                    ctx.clock(),
                    waitTime)
                : new SqsQueueDriver(aws, sqsEndpoint, sqsPrefix, ctx.clock(), waitTime);
        if (snapshotSqsFailedJobs != null) {
          sqs.failedJobsIn(snapshotSqsFailedJobs.apply(ctx));
        }
        manager.registerDriver("sqs", sqs);
      }
      for (Map.Entry<String, Function<BootContext, QueueDriver>> entry : snapshotDrivers.entrySet()) {
        manager.registerDriver(entry.getKey(), entry.getValue().apply(ctx));
      }
      if (snapshotBatchRepo != null) {
        manager.batchRepository(snapshotBatchRepo.apply(ctx));
      }
      for (JobRegistration<?> reg : snapshotJobs) {
        manager.registerJob(reg);
      }
      return manager;
    };
  }
}
