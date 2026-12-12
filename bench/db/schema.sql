-- The one schema every benchmarked app reads and writes. Mirrors examples/hello.
CREATE TABLE users (
    id         bigserial PRIMARY KEY,
    name       varchar(255) NOT NULL,
    email      varchar(255) NOT NULL UNIQUE,
    created_at timestamp(0) NOT NULL,
    updated_at timestamp(0) NOT NULL
);

CREATE TABLE posts (
    id                bigserial PRIMARY KEY,
    user_id           bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    title             varchar(255) NOT NULL UNIQUE,
    body              text NOT NULL,
    published_at      timestamp(0),
    last_commented_at timestamp(0),
    created_at        timestamp(0) NOT NULL,
    updated_at        timestamp(0) NOT NULL
);
CREATE INDEX posts_user_id_index ON posts (user_id);
CREATE INDEX posts_published_at_index ON posts (published_at);

CREATE TABLE comments (
    id         bigserial PRIMARY KEY,
    post_id    bigint NOT NULL REFERENCES posts (id) ON DELETE CASCADE,
    user_id    bigint NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    body       text NOT NULL,
    created_at timestamp(0) NOT NULL,
    updated_at timestamp(0) NOT NULL
);
CREATE INDEX comments_post_id_index ON comments (post_id);
CREATE INDEX comments_user_id_index ON comments (user_id);
