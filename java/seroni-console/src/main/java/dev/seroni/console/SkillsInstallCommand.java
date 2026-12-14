package dev.seroni.console;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/// Installs Seroni's coding-agent `SKILL.md` into `.agents/skills/seroni/SKILL.md` (matching
/// Laravel's built-in agent skill installers).
@Command(name = "skills:install", description = "Install Seroni coding-agent skill files.")
final class SkillsInstallCommand implements Callable<Integer> {

  private final GeneratorContext context;

  @Spec
  @SuppressWarnings("NullAway.Init")
  CommandSpec spec;

  @Option(names = "--dir", description = "Target directory for the installed skill file.")
  @Nullable Path dir;

  SkillsInstallCommand(GeneratorContext context) {
    this.context = context;
  }

  @Override
  public Integer call() {
    PrintWriter out = spec.commandLine().getOut();
    PrintWriter err = spec.commandLine().getErr();
    try {
      Path targetDir =
          dir != null ? dir : context.projectRoot().resolve(".agents/skills/seroni");
      Files.createDirectories(targetDir);
      Path skillFile = targetDir.resolve("SKILL.md");
      Files.writeString(skillFile, EmbeddedDocs.agentSkillMarkdown(), StandardCharsets.UTF_8);
      out.println("Installed Seroni agent skill at " + skillFile);
      out.flush();
      return 0;
    } catch (Exception e) {
      err.println("Failed to install agent skills: " + e.getMessage());
      err.flush();
      return 1;
    }
  }
}
