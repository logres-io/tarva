-- GET /api/posts?page=N with a random page per request, seeded per thread so runs repeat.
local threads = 0

function setup(thread)
  thread:set("id", threads)
  threads = threads + 1
end

function init(args)
  math.randomseed(2000 + id)
end

function request()
  return wrk.format("GET", "/api/posts?page=" .. math.random(1, 60))
end
