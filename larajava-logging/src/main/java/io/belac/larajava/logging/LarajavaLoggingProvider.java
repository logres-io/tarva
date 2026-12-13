package io.belac.larajava.logging;

import org.slf4j.ILoggerFactory;
import org.slf4j.IMarkerFactory;
import org.slf4j.helpers.BasicMarkerFactory;
import org.slf4j.helpers.NOPMDCAdapter;
import org.slf4j.spi.MDCAdapter;
import org.slf4j.spi.SLF4JServiceProvider;

/// What SLF4J finds on the class path (`META-INF/services`). The `LOG_*` variables are read
/// when the first logger is asked for (`RuntimeSettings`), so `LOG_LEVEL` in `.env` works
/// before the application has been configured. The MDC is a `ThreadLocal`, which Larajava does
/// not use, so MDC values are accepted and dropped.
public final class LarajavaLoggingProvider implements SLF4JServiceProvider {

  /// The SLF4J API this was written against.
  private static final String REQUESTED_API_VERSION = "2.0.99";

  private static final LarajavaLoggerFactory CURRENT = new LarajavaLoggerFactory(LogSettings.defaults());

  private final IMarkerFactory markers = new BasicMarkerFactory();
  private final MDCAdapter mdc = new NOPMDCAdapter();

  static LarajavaLoggerFactory factory() {
    return CURRENT;
  }

  @Override
  public void initialize() {
    // Nothing to do: the factory exists, and its settings are read on first use.
  }

  @Override
  public ILoggerFactory getLoggerFactory() {
    return CURRENT;
  }

  @Override
  public IMarkerFactory getMarkerFactory() {
    return markers;
  }

  @Override
  public MDCAdapter getMDCAdapter() {
    return mdc;
  }

  @Override
  public String getRequestedApiVersion() {
    return REQUESTED_API_VERSION;
  }
}
