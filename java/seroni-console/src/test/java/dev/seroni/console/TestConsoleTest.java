package dev.seroni.console;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.seroni.foundation.Application;
import dev.seroni.http.Response;
import org.junit.jupiter.api.Test;

class TestConsoleTest {

  @Test
  void artisanRunsBuiltInAndCustomCommandsWithFluentAssertions() {
    try (Application app = Application.configure()
        .withRouting(r -> r.get("/health", req -> Response.text("ok")))
        .build()) {
      TestConsole console = TestConsole.of(app).command("demo:greet", new TestGreetCommand());

      PendingCommand routeList = console.artisan("route:list")
          .assertSuccessful()
          .assertOk()
          .expectsOutputToContain("/health")
          .doesntExpectOutputToContain("/missing-route");
      assertThat(routeList.exitCode()).isZero();
      assertThat(routeList.outputLines()).isNotEmpty();

      console.artisan("demo:greet", "--name=Ada")
          .assertExitCode(0)
          .expectsOutput("Hello, Ada!")
          .expectsOutput("Done.")
          .expectsOutput("Hello, Ada!\nDone.")
          .doesntExpectOutput("Hello, World!");

      PendingCommand failed = console.call("demo:greet", "--name=Ada", "--fail")
          .assertFailed()
          .assertExitCode(2)
          .expectsErrorOutput("Something went wrong for Ada")
          .expectsErrorOutputToContain("went wrong");
      assertThat(failed.errorOutput()).contains("Ada");
    }
  }

  @Test
  void failedAssertionsRaiseClearAssertionErrors() {
    try (Application app = Application.configure().build()) {
      TestConsole console = TestConsole.of(app).command("demo:greet", new TestGreetCommand());

      PendingCommand ok = console.artisan("demo:greet");
      assertThatThrownBy(ok::assertFailed).isInstanceOf(AssertionError.class);
      assertThatThrownBy(() -> ok.expectsOutput("Not printed")).isInstanceOf(AssertionError.class);
      assertThatThrownBy(() -> ok.doesntExpectOutput("Done.")).isInstanceOf(AssertionError.class);
      assertThatThrownBy(() -> ok.doesntExpectOutputToContain("Hello"))
          .isInstanceOf(AssertionError.class);

      PendingCommand fail = console.artisan("demo:greet", "--fail");
      assertThatThrownBy(fail::assertSuccessful).isInstanceOf(AssertionError.class);
      assertThatThrownBy(() -> fail.expectsErrorOutput("Other error"))
          .isInstanceOf(AssertionError.class);
    }
  }
}
