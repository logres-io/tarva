package dev.seroni.console;

import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/// Searches and displays Seroni's embedded reference documentation (`docs [topic] [--search]`).
@Command(name = "docs", description = "Browse or search embedded Seroni documentation.")
final class DocsCommand implements Callable<Integer> {

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Parameters(index = "0", arity = "0..1", description = "Topic name (omit to list all topics).")
  @Nullable String topic;

  @Option(names = {"-s", "--search"}, description = "Search embedded docs for a keyword.")
  @Nullable String search;

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    if (search != null && !search.isBlank()) {
      List<String> hits = EmbeddedDocs.search(search);
      if (hits.isEmpty()) {
        out.println("No documentation topics matched '" + search + "'.");
      } else {
        out.println("Matching topics for '" + search + "':");
        for (String hit : hits) {
          out.println("  - " + hit);
        }
      }
      out.flush();
      return 0;
    }
    if (topic == null || topic.isBlank()) {
      out.println("Available Seroni documentation topics:");
      for (String name : EmbeddedDocs.topicNames()) {
        out.println("  - " + name);
      }
      out.println("\nRun `docs <topic>` to read a topic or `docs --search <query>`.");
      out.flush();
      return 0;
    }
    String body = EmbeddedDocs.topic(topic);
    if (body == null) {
      err.println("Unknown docs topic '" + topic + "'. Available: " + EmbeddedDocs.topicNames());
      err.flush();
      return 1;
    }
    out.print(body);
    out.flush();
    return 0;
  }
}
