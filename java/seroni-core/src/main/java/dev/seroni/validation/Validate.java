package dev.seroni.validation;

import dev.seroni.foundation.Current;
import dev.seroni.http.HttpException;
import dev.seroni.http.Request;

/// Validates request input into an `@Input` record.
///
/// ```java
/// StorePost form = Validate.input(StorePost.class);   // or request.validate(StorePost.class)
/// ```
///
/// The steps, in order:
///
/// 1. **Bind.** The generated binder reads every field into the record, converting types. A
///    value of the wrong type is recorded (`The age field must be an integer.`), not thrown,
///    and a missing value of a non-nullable component gets a placeholder and is recorded as
///    missing. Binding has no side effects, so it is safe before authorization.
/// 2. **Authorize.** [FormRequest#authorize()] runs on the bound record; a denial answers 403
///    at once, so a caller who may not send the input never learns which fields are wrong.
/// 3. **Rules.** [FormRequest#rules()] runs, skipping fields that failed to bind. A field still
///    missing that no rule reported gets `The x field is required.`.
/// 4. **Fail or return.** Any message makes a [ValidationException] (422) with type errors and
///    rule errors together, in the order of the record's components.
public final class Validate {

  private Validate() {}

  /// The current request's input.
  public static <T extends Record & FormRequest> T input(Class<T> type) {
    return input(Current.request(), type);
  }

  /// A request's input: see [InputData#of(Request)] for where it is read from.
  public static <T extends Record & FormRequest> T input(Request request, Class<T> type) {
    return input(InputData.of(request), type);
  }

  /// Input that has already been read.
  public static <T extends Record & FormRequest> T input(InputData data, Class<T> type) {
    InputMeta<T> meta = InputMeta.of(type);
    InputData prepared = meta.hasTransforms() ? meta.transform(data) : data;
    ValidationErrors errors = new ValidationErrors();
    T input = meta.bind(prepared, errors);
    Authorization authorization = input.authorize();
    if (!authorization.allowed()) {
      throw new HttpException(403, authorization.message());
    }
    new Validator(prepared, meta, errors, input.messages(), input.attributes()).run(input.rules());
    errors.reportMissing();
    if (!errors.isEmpty()) {
      throw new ValidationException(errors.inOrderOf(meta.fields()), input.errorBag());
    }
    return input;
  }
}
