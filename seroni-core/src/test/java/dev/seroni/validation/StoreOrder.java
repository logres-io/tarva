package dev.seroni.validation;

import static dev.seroni.validation.Rule.alphaDash;
import static dev.seroni.validation.Rule.each;
import static dev.seroni.validation.Rule.email;
import static dev.seroni.validation.Rule.field;
import static dev.seroni.validation.Rule.max;
import static dev.seroni.validation.Rule.min;
import static dev.seroni.validation.Rule.required;

import dev.seroni.ValueBased;
import java.util.List;
import org.jspecify.annotations.Nullable;

/// Nested inputs and lists, with rules that reach into them.
@ValueBased
@Input
public record StoreOrder(
    Author author, List<LineItem> items, List<String> tags, @Nullable Author reviewer)
    implements FormRequest {

  @Override
  public Authorization authorize() {
    return Authorization.allow();
  }

  @Override
  public Rules rules() {
    return Rules.of(
        field(StoreOrder_.AUTHOR + "." + Author_.NAME, max(10)),
        field(StoreOrder_.AUTHOR + "." + Author_.EMAIL, email()),
        field(StoreOrder_.ITEMS, required(), each(
            field(LineItem_.SKU, alphaDash()),
            field(LineItem_.QUANTITY, min(1)))),
        field(StoreOrder_.TAGS, max(3), each(max(5))));
  }
}
