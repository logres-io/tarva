package dev.tarva.mail;

import dev.tarva.ValueBased;

@ValueBased
record WelcomeMailable(String name, String verifyUrl) implements Mailable {

  @Override
  public MailMessage build() {
    return MailMessage.create()
        .subject("Welcome, " + name)
        .html("<h1>Hello " + name + "</h1><a href=\"" + verifyUrl + "\">Verify</a>")
        .text("Hello " + name + " - verify at " + verifyUrl)
        .tag("onboarding");
  }
}
