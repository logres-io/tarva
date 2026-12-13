package io.belac.larajava.database.factory;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/// Lightweight, deterministic fake-data generator for [Factory] definitions. Uses an injected
/// [Random] and [InstantSource] with zero external dependencies.
public final class FakeData {

  private static final String[] FIRST_NAMES = {
      "Ada", "Alan", "Grace", "Linus", "Margaret", "Donald", "Barbara", "Ken",
      "Dennis", "Edsger", "Frances", "Leslie", "Niklaus", "Radia", "Tim", "Shafi"
  };

  private static final String[] LAST_NAMES = {
      "Lovelace", "Turing", "Hopper", "Torvalds", "Hamilton", "Knuth", "Liskov", "Thompson",
      "Ritchie", "Dijkstra", "Allen", "Lamport", "Wirth", "Perlman", "Berners", "Goldwasser"
  };

  private static final String[] WORDS = {
      "amber", "beacon", "cedar", "delta", "ember", "falcon", "glacier", "harbor",
      "indigo", "jasper", "kestrel", "lantern", "meadow", "nebula", "orchid", "pebble",
      "quartz", "river", "summit", "timber", "umbra", "valley", "willow", "zenith"
  };

  private static final String[] DOMAINS = {
      "example.test", "demo.test", "acme.test", "larajava.test"
  };

  private final Random random;
  private final InstantSource clock;
  private final AtomicLong uniqueCounter = new AtomicLong(1);

  public FakeData(Random random, InstantSource clock) {
    this.random = random;
    this.clock = clock;
  }

  public FakeData(long seed, InstantSource clock) {
    this(new Random(seed), clock);
  }

  public String firstName() {
    return FIRST_NAMES[random.nextInt(FIRST_NAMES.length)];
  }

  public String lastName() {
    return LAST_NAMES[random.nextInt(LAST_NAMES.length)];
  }

  public String name() {
    return firstName() + " " + lastName();
  }

  public String username() {
    return firstName().toLowerCase(Locale.ROOT) + "."
        + lastName().toLowerCase(Locale.ROOT) + uniqueCounter.getAndIncrement();
  }

  public String email() {
    return firstName().toLowerCase(Locale.ROOT) + "."
        + lastName().toLowerCase(Locale.ROOT) + "@" + DOMAINS[random.nextInt(DOMAINS.length)];
  }

  public String uniqueEmail() {
    long seq = uniqueCounter.getAndIncrement();
    return firstName().toLowerCase(Locale.ROOT) + "."
        + lastName().toLowerCase(Locale.ROOT) + "." + seq
        + "@" + DOMAINS[random.nextInt(DOMAINS.length)];
  }

  public String word() {
    return WORDS[random.nextInt(WORDS.length)];
  }

  public String words(int count) {
    if (count < 1) {
      throw new IllegalArgumentException("word count must be at least 1");
    }
    StringBuilder sb = new StringBuilder(count * 8);
    for (int i = 0; i < count; i++) {
      if (i > 0) {
        sb.append(' ');
      }
      sb.append(word());
    }
    return sb.toString();
  }

  public String sentence(int wordCount) {
    String raw = words(wordCount);
    return Character.toUpperCase(raw.charAt(0)) + raw.substring(1) + ".";
  }

  public String paragraph(int sentences) {
    if (sentences < 1) {
      throw new IllegalArgumentException("sentence count must be at least 1");
    }
    StringBuilder sb = new StringBuilder(sentences * 48);
    for (int i = 0; i < sentences; i++) {
      if (i > 0) {
        sb.append(' ');
      }
      sb.append(sentence(5 + random.nextInt(5)));
    }
    return sb.toString();
  }

  public String slug(int wordCount) {
    if (wordCount < 1) {
      throw new IllegalArgumentException("word count must be at least 1");
    }
    StringBuilder sb = new StringBuilder(wordCount * 8);
    for (int i = 0; i < wordCount; i++) {
      if (i > 0) {
        sb.append('-');
      }
      sb.append(word());
    }
    return sb.toString();
  }

  public String url() {
    return "https://" + DOMAINS[random.nextInt(DOMAINS.length)] + "/" + slug(2);
  }

  public UUID uuid() {
    return new UUID(random.nextLong(), random.nextLong());
  }

  public int numberBetween(int minInclusive, int maxInclusive) {
    if (maxInclusive < minInclusive) {
      throw new IllegalArgumentException("max must be >= min");
    }
    return minInclusive + random.nextInt(maxInclusive - minInclusive + 1);
  }

  public boolean booleanChance(double probability) {
    return random.nextDouble() < probability;
  }

  @SafeVarargs
  public final <T> T oneOf(T... items) {
    if (items.length == 0) {
      throw new IllegalArgumentException("oneOf requires at least one item");
    }
    return items[random.nextInt(items.length)];
  }

  public <T> T oneOf(List<T> items) {
    if (items.isEmpty()) {
      throw new IllegalArgumentException("oneOf requires at least one item");
    }
    return items.get(random.nextInt(items.size()));
  }

  public Instant pastInstant(Duration maxAgo) {
    long millis = Math.max(1L, maxAgo.toMillis());
    long offset = Math.floorMod(random.nextLong(), millis);
    return clock.instant().minusMillis(offset);
  }

  public Instant futureInstant(Duration maxAhead) {
    long millis = Math.max(1L, maxAhead.toMillis());
    long offset = Math.floorMod(random.nextLong(), millis);
    return clock.instant().plusMillis(offset);
  }
}
