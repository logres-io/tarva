package io.belac.larajava.views.jte;

import gg.jte.Content;
import gg.jte.TemplateOutput;
import io.belac.larajava.ValueBased;
import io.belac.larajava.view.Html;

/// Adapts trusted [Html] markup into JTE [Content] so it renders without double-escaping.
@ValueBased
public record JteHtmlContent(Html html) implements Content {

  public static JteHtmlContent of(Html html) {
    return new JteHtmlContent(html);
  }

  @Override
  public void writeTo(TemplateOutput output) {
    output.writeContent(html.value());
  }

  @Override
  public boolean isEmptyContent() {
    return html.value().isEmpty();
  }
}
