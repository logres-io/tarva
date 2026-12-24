package dev.tarva.mail;

import dev.tarva.aws.AwsCredentials;
import dev.tarva.config.Config;
import dev.tarva.foundation.AfterCommit;
import dev.tarva.foundation.BootContext;
import dev.tarva.foundation.ServiceKey;
import dev.tarva.queue.Backoff;
import dev.tarva.queue.JobRegistration;
import dev.tarva.queue.PendingDispatch;
import dev.tarva.queue.Queue;
import dev.tarva.queue.QueueManager;
import java.time.Duration;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// Manages configured [Mailer] transports (`log`, `array`, `discard`, `resend`, `ses`, `failover`),
/// default sender address, queued mail delivery, and per-application [MailFake] isolation.
public final class MailManager {

  public static final ServiceKey<MailManager> KEY = ServiceKey.create("mail");

  private final String defaultMailer;
  private final Address defaultFrom;
  private final InstantSource clock;
  private final ConcurrentHashMap<String, Mailer> mailers = new ConcurrentHashMap<>();
  private volatile @Nullable MailFake fake;

  public MailManager(String defaultMailer, Address defaultFrom, InstantSource clock) {
    this.defaultMailer = defaultMailer;
    this.defaultFrom = defaultFrom;
    this.clock = clock;
  }

  public static MailManager boot(BootContext ctx) {
    Config cfg = ctx.config();
    String defaultMailer = cfg.string("mail.mailer", "log");
    String fromEmail = cfg.string("mail.from.address", "hello@example.com");
    String fromName = cfg.string("mail.from.name", cfg.appName());
    Address from = Address.of(fromEmail, fromName);

    MailManager manager = new MailManager(defaultMailer, from, ctx.clock());
    manager.register("log", new LogMailer(ctx.clock()));
    manager.register("array", new ArrayMailer(ctx.clock()));
    DiscardMailer discard = new DiscardMailer(ctx.clock());
    manager.register("discard", discard);
    manager.register("null", discard);

    String smtpHost = cfg.string("mail.host", "");
    if (!smtpHost.isEmpty()) {
      int smtpPort = cfg.integer("mail.port", 587);
      String smtpUser = cfg.string("mail.username", "");
      String smtpPass = cfg.string("mail.password", "");
      String smtpEnc = cfg.string("mail.encryption", "tls");
      String ehlo = cfg.string("mail.ehlo_domain", "localhost");
      manager.register(
          "smtp",
          new SmtpMailer(
              new SmtpConfig(
                  smtpHost,
                  smtpPort,
                  smtpUser.isEmpty() ? null : smtpUser,
                  smtpPass.isEmpty() ? null : smtpPass,
                  smtpEnc,
                  Duration.ofSeconds(15),
                  ehlo),
              ctx.clock()));
    }

    String resendKey = cfg.string("resend.api_key", "");
    if (!resendKey.isEmpty()) {
      String baseUrl = cfg.string("resend.base_url", ResendMailer.DEFAULT_BASE_URL);
      manager.register("resend", new ResendMailer(resendKey, baseUrl, ctx.clock()));
    }

    AwsCredentials aws = AwsCredentials.fromConfig(cfg);
    if (aws != null) {
      String sesEndpoint = cfg.string("aws.ses.endpoint", "");
      SesMailer ses =
          sesEndpoint.isEmpty()
              ? new SesMailer(aws, ctx.clock())
              : new SesMailer(aws, sesEndpoint, ctx.clock());
      manager.register("ses", ses);
    }

    manager.registerFailover(cfg);

    QueueManager queueManager = ctx.findService(QueueManager.KEY);
    if (queueManager != null) {
      registerQueuedMailJob(queueManager, manager);
    }
    return manager;
  }

  /// Registers the internal [QueuedMailJob] handler on `queueManager` so `Mail.queue(...)` works.
  public static void registerQueuedMailJob(QueueManager queueManager, MailManager mailManager) {
    queueManager.registerJobIfAbsent(
        new JobRegistration<>(
            QueuedMailJob.JOB_NAME,
            QueuedMailJob.class,
            null,
            null,
            3,
            0,
            Backoff.none(),
            null,
            null,
            job -> mailManager.deliver(job.toEmail(), null, job.mailer()),
            null));
  }

  public MailManager register(String name, Mailer mailer) {
    mailers.put(name, mailer);
    return this;
  }

  /// Registers the `failover` mailer from `MAIL_FAILOVER_MAILERS`. By default it tries every
  /// configured service. It does not end with `log`, which would count mail as sent that nobody gets.
  public MailManager registerFailover(Config cfg) {
    String services =
        Stream.of("smtp", "resend", "ses")
            .filter(mailers::containsKey)
            .collect(Collectors.joining(","));
    String fallbackDefault = services.isEmpty() ? "log" : services;
    String raw = cfg.string("mail.failover_mailers", fallbackDefault);
    List<Mailer> chain = new ArrayList<>();
    for (String part : raw.split(",")) {
      String trimmed = part.strip();
      if (!trimmed.isEmpty() && mailers.containsKey(trimmed)) {
        chain.add(mailers.get(trimmed));
      }
    }
    if (!chain.isEmpty()) {
      register("failover", new FailoverMailer(chain));
    }
    return this;
  }

  public Address defaultFrom() {
    return defaultFrom;
  }

  public Mailer mailer() {
    return mailer(defaultMailer);
  }

  public Mailer mailer(String name) {
    Mailer m = mailers.get(name);
    if (m == null) {
      throw new IllegalStateException(
          "mailer '" + name + "' is not configured (available: " + mailers.keySet() + ")");
    }
    return m;
  }

  public PendingMail pending() {
    return new PendingMail(this);
  }

  SentMessage deliver(Email email, @Nullable Mailable mailable, @Nullable String mailerName) {
    String resolved = mailerName != null ? mailerName : defaultMailer;
    MailFake activeFake = fake;
    if (activeFake != null) {
      activeFake.record(new SentMail(email, mailable, resolved, false, Duration.ZERO));
      return new SentMessage("fake-" + UUID.randomUUID(), email, resolved, clock.instant());
    }
    return mailer(resolved).send(email);
  }

  void enqueue(
      Email email,
      @Nullable Mailable mailable,
      @Nullable String mailerName,
      @Nullable String queueName,
      @Nullable String queueConnection,
      Duration delay) {
    String resolved = mailerName != null ? mailerName : defaultMailer;
    MailFake activeFake = fake;
    if (activeFake != null) {
      SentMail record = new SentMail(email, mailable, resolved, true, delay);
      if (AfterCommit.isActive()) {
        AfterCommit.runOrDefer(() -> activeFake.record(record));
      } else {
        activeFake.record(record);
      }
      return;
    }

    if (QueueManager.KEY.isBound()) {
      registerQueuedMailJob(QueueManager.KEY.get(), this);
    }
    PendingDispatch dispatch = Queue.of(QueuedMailJob.of(resolved, email));
    if (queueName != null) {
      dispatch.onQueue(queueName);
    }
    if (queueConnection != null) {
      dispatch.onConnection(queueConnection);
    }
    if (!delay.isZero()) {
      dispatch.delay(delay);
    }
    dispatch.dispatch();
  }

  void installFake(@Nullable MailFake mailFake) {
    this.fake = mailFake;
  }
}
