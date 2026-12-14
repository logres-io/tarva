package dev.seroni.database.factory;

import dev.seroni.database.Values;
import dev.seroni.database.model.Post;
import dev.seroni.database.model.PostStatus;
import dev.seroni.database.model.Post_;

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
