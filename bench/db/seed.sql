-- Deterministic data: 100 users, 1,000 posts (ids 1..900 published), 5,000 comments.
INSERT INTO users (name, email, created_at, updated_at)
SELECT 'User ' || n, 'user' || n || '@example.com',
       timestamp '2026-01-01 00:00:00', timestamp '2026-01-01 00:00:00'
FROM generate_series(1, 100) AS n;

INSERT INTO posts (user_id, title, body, published_at, created_at, updated_at)
SELECT (n % 100) + 1,
       'Post number ' || n,
       repeat('Lorem ipsum dolor sit amet, consectetur adipiscing elit. ', 4),
       CASE WHEN n <= 900 THEN timestamp '2026-01-01 00:00:00' + n * interval '1 hour' END,
       timestamp '2026-01-01 00:00:00' + n * interval '1 hour',
       timestamp '2026-01-01 00:00:00' + n * interval '1 hour'
FROM generate_series(1, 1000) AS n;

INSERT INTO comments (post_id, user_id, body, created_at, updated_at)
SELECT (n % 1000) + 1, (n % 100) + 1, 'Comment number ' || n,
       timestamp '2026-02-01 00:00:00' + n * interval '1 minute',
       timestamp '2026-02-01 00:00:00' + n * interval '1 minute'
FROM generate_series(1, 5000) AS n;

ANALYZE;
