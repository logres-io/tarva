package io.belac.larajava.mail;

import io.belac.larajava.view.Html;
import io.belac.larajava.view.Views;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Fluent email message builder supporting HTML/text bodies, JTE views via [Views#render],
/// attachments, custom headers, and tags.
public final class MailMessage {

  private @Nullable Address from;
  private final List<Address> to = new ArrayList<>();
  private final List<Address> cc = new ArrayList<>();
  private final List<Address> bcc = new ArrayList<>();
  private final List<Address> replyTo = new ArrayList<>();
  private String subject = "";
  private @Nullable String html;
  private @Nullable String text;
  private final List<MailAttachment> attachments = new ArrayList<>();
  private final Map<String, String> headers = new LinkedHashMap<>();
  private final List<String> tags = new ArrayList<>();

  private MailMessage() {}

  public static MailMessage create() {
    return new MailMessage();
  }

  public MailMessage from(String email) {
    this.from = Address.of(email);
    return this;
  }

  public MailMessage from(String email, String name) {
    this.from = Address.of(email, name);
    return this;
  }

  public MailMessage from(Address address) {
    this.from = address;
    return this;
  }

  public MailMessage to(String... emails) {
    for (String e : emails) {
      to.add(Address.of(e));
    }
    return this;
  }

  public MailMessage to(String email, String name) {
    to.add(Address.of(email, name));
    return this;
  }

  public MailMessage to(Address address) {
    to.add(address);
    return this;
  }

  public MailMessage cc(String... emails) {
    for (String e : emails) {
      cc.add(Address.of(e));
    }
    return this;
  }

  public MailMessage cc(Address address) {
    cc.add(address);
    return this;
  }

  public MailMessage bcc(String... emails) {
    for (String e : emails) {
      bcc.add(Address.of(e));
    }
    return this;
  }

  public MailMessage bcc(Address address) {
    bcc.add(address);
    return this;
  }

  public MailMessage replyTo(String email) {
    replyTo.add(Address.of(email));
    return this;
  }

  public MailMessage replyTo(Address address) {
    replyTo.add(address);
    return this;
  }

  public MailMessage subject(String subject) {
    this.subject = subject;
    return this;
  }

  public MailMessage html(String html) {
    this.html = html;
    return this;
  }

  public MailMessage html(Html html) {
    this.html = html.value();
    return this;
  }

  public MailMessage text(String text) {
    this.text = text;
    return this;
  }

  /// Renders a view template via [Views#render(String, Map)] into the HTML body.
  public MailMessage view(String viewName, Map<String, ?> data) {
    this.html = Views.render(viewName, data).value();
    return this;
  }

  /// Renders a view template via [Views#render(String, Object...)] into the HTML body.
  public MailMessage view(String viewName, @Nullable Object... pairs) {
    this.html = Views.render(viewName, pairs).value();
    return this;
  }

  /// Renders a view template via [Views#render(String, Map)] into the plain-text body.
  public MailMessage textView(String viewName, Map<String, ?> data) {
    this.text = Views.render(viewName, data).value();
    return this;
  }

  public MailMessage attach(MailAttachment attachment) {
    attachments.add(attachment);
    return this;
  }

  public MailMessage attach(String filename, byte[] data, String contentType) {
    attachments.add(MailAttachment.of(filename, data, contentType));
    return this;
  }

  public MailMessage attachPath(Path path, String contentType) {
    attachments.add(MailAttachment.fromPath(path, contentType));
    return this;
  }

  public MailMessage header(String name, String value) {
    headers.put(name, value);
    return this;
  }

  public MailMessage tag(String tag) {
    tags.add(tag);
    return this;
  }

  public Email build(Address defaultFrom) {
    return build(defaultFrom, List.of(), List.of(), List.of(), List.of());
  }

  Email build(
      Address defaultFrom,
      List<Address> extraTo,
      List<Address> extraCc,
      List<Address> extraBcc,
      List<Address> extraReplyTo) {
    List<Address> mergedTo = merge(extraTo, to);
    List<Address> mergedCc = merge(extraCc, cc);
    List<Address> mergedBcc = merge(extraBcc, bcc);
    List<Address> mergedReplyTo = merge(extraReplyTo, replyTo);
    Address resolvedFrom = from != null ? from : defaultFrom;
    return new Email(
        resolvedFrom,
        mergedTo,
        mergedCc,
        mergedBcc,
        mergedReplyTo,
        subject,
        html,
        text,
        attachments,
        headers,
        tags);
  }

  private static List<Address> merge(List<Address> first, List<Address> second) {
    if (first.isEmpty()) {
      return second;
    }
    if (second.isEmpty()) {
      return first;
    }
    List<Address> out = new ArrayList<>(first.size() + second.size());
    out.addAll(first);
    out.addAll(second);
    return out;
  }
}
