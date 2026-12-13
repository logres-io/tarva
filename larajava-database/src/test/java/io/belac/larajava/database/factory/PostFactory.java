package io.belac.larajava.database.factory;

import io.belac.larajava.database.Values;
import io.belac.larajava.database.model.Post;
import io.belac.larajava.database.model.PostStatus;
import io.belac.larajava.database.model.Post_;

final class PostFactory extends Factory<Post> {

  static PostFactory factory() {
    return new PostFactory();
  }

  @Override
  protected Class<Post> modelType() {
    return Post.class;
  }

  @Override
  protected Values definition(FakeData fake) {
    return Values.of(
        Post_.TITLE, fake.sentence(4),
        Post_.BODY, fake.paragraph(2),
        Post_.STATUS, PostStatus.PUBLISHED,
        Post_.VOTES, (long) fake.numberBetween(1, 100));
  }
}
