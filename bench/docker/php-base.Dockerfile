# serversideup's PHP CLI image with Swoole added, built once so that the app's own build
# (php.Dockerfile) installs Composer packages and nothing else.
FROM serversideup/php:8.4-cli
USER root
RUN install-php-extensions swoole
USER www-data
