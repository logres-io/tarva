package io.belac.larajava.config;

/// A setting is missing or cannot be read. The message names the environment variable to fix.
public final class ConfigException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public ConfigException(String message) {
    super(message);
  }
}
