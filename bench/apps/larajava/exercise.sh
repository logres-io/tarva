#!/bin/sh
# Exercises the running benchmark app before an AOT cache or a native image is made from it:
# every route the benchmark uses, the error paths included, then a few seconds of load on each.
#
#   exercise.sh <base url> <directory of the harness's wrk scripts>
set -eu
base=$1
scripts=$2

tries=0
until curl -fs -o /dev/null "$base/api/text"; do
  tries=$((tries + 1))
  [ "$tries" -lt 300 ] || exit 1
  sleep 0.1
done
for route in /api/text /api/json /api/echo/ada/42 /api/echo/ada/x /api/posts/7 /api/posts/999999 \
    '/api/posts?page=2' /nowhere; do
  curl -s -o /dev/null "$base$route"
done
curl -s -o /dev/null -X POST -H 'Content-Type: application/json' -d '{"body":"hi","user_id":3}' "$base/api/posts/7/comments"
curl -s -o /dev/null -X POST -H 'Content-Type: application/json' -d '{"user_id":999999}' "$base/api/posts/7/comments"
curl -s -o /dev/null -X POST -H 'Content-Type: application/json' -d '{nope' "$base/api/posts/7/comments"
wrk -t2 -c16 -d4s "$base/api/text" >/dev/null
wrk -t2 -c16 -d4s "$base/api/json" >/dev/null
wrk -t2 -c16 -d4s "$base/api/echo/ada/42" >/dev/null
wrk -t2 -c16 -d4s -s "$scripts/posts_show.lua" "$base/api/posts/1" >/dev/null
wrk -t2 -c16 -d4s -s "$scripts/posts_index.lua" "$base/api/posts" >/dev/null
wrk -t2 -c16 -d4s -s "$scripts/comments_store.lua" "$base/api/posts/1/comments" >/dev/null
