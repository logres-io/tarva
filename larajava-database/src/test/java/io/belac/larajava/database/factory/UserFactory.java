package io.belac.larajava.database.factory;

import io.belac.larajava.database.Values;
import io.belac.larajava.database.model.User;
import io.belac.larajava.database.model.User_;

final class UserFactory extends Factory<User> {

  static UserFactory factory() {
    return new UserFactory();
  }

  Factory<User> admin() {
    return state(Values.of(User_.ADMIN, true));
  }

  @Override
  protected Class<User> modelType() {
    return User.class;
  }

  @Override
  protected Values definition(FakeData fake) {
    return Values.of(
        User_.NAME, fake.name(),
        User_.EMAIL, fake.uniqueEmail());
  }
}
