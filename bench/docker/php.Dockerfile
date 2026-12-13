# syntax=docker/dockerfile:1
# Laravel PHP on Octane with Swoole. The benchenv build context holds the .env the harness's
# environment was written to, because `artisan optimize` caches the configuration at build time.
FROM larajava-bench-php
USER root
WORKDIR /app
COPY . .
COPY --from=benchenv .env /app/.env
RUN --mount=type=bind,from=composercache,target=/composer-cache,rw \
    COMPOSER_CACHE_DIR=/composer-cache COMPOSER_ALLOW_SUPERUSER=1 \
    composer install --no-dev --optimize-autoloader --no-interaction --no-progress \
 && php artisan optimize \
 && chown -R www-data:www-data /app
USER www-data
