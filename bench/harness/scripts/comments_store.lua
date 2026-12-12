-- POST /api/posts/{post}/comments to a random post as a random user, seeded per thread.
local threads = 0

function setup(thread)
  thread:set("id", threads)
  threads = threads + 1
end

function init(args)
  math.randomseed(3000 + id)
end

local headers = { ["Content-Type"] = "application/json", ["Accept"] = "application/json" }

function request()
  local body = '{"body":"A comment from the benchmark","user_id":' .. math.random(1, 100) .. '}'
  return wrk.format("POST", "/api/posts/" .. math.random(1, 1000) .. "/comments", headers, body)
end
