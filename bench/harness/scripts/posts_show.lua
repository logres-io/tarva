-- GET /api/posts/{post} with a random id per request, seeded per thread so runs repeat.
local threads = 0

function setup(thread)
  thread:set("id", threads)
  threads = threads + 1
end

function init(args)
  math.randomseed(1000 + id)
end

function request()
  return wrk.format("GET", "/api/posts/" .. math.random(1, 1000))
end
