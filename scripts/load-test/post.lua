-- Run from the repository root; pass an existing topic ID after --.
-- wrk -t2 -c10 -d10s -s scripts/load-test/post.lua URL -- TOPIC_ID
local threads = {}

setup = function(thread)
    table.insert(threads, thread)
end

init = function(args)
    local topic_id = tonumber(args[1])
    if not topic_id or topic_id <= 0 or topic_id % 1 ~= 0 then
        error("Pass a positive topic ID after --")
    end

    wrk.method = "POST"
    wrk.headers["Content-Type"] = "application/json"
    wrk.body = string.format(
        '{"questionSource":"QUESTION_BANK","skillId":"java-backend",'
        .. '"topicId":%d,"difficulty":"mid","questionCount":3}', topic_id)
    success = 0
    rate_limited = 0
    other_error = 0
end

response = function(status, headers, body)
    local code = body and tonumber(string.match(body, '"code"%s*:%s*(%-?%d+)'))
    if status == 200 and code == 0 then
        success = success + 1
    elseif status == 200 and code == 8001 then
        rate_limited = rate_limited + 1
    else
        other_error = other_error + 1
    end
end

done = function(summary, latency, requests)
    local passed, limited, errors = 0, 0, 0
    for _, thread in ipairs(threads) do
        passed = passed + (thread:get("success") or 0)
        limited = limited + (thread:get("rate_limited") or 0)
        errors = errors + (thread:get("other_error") or 0)
    end
    local seconds = summary.duration / 1000000
    io.write(string.format("Duration: %.2f s\n", seconds))
    io.write(string.format("Requests: %d\n", summary.requests))
    io.write(string.format("Business success (code=0): %d\n", passed))
    io.write(string.format("Rate limited (code=8001): %d\n", limited))
    io.write(string.format("Other response errors: %d\n", errors))
    io.write(string.format("Mean latency: %.2f ms\n", latency.mean / 1000))
    io.write(string.format("P99 latency: %.2f ms\n", latency:percentile(99) / 1000))
    if seconds > 0 then
        io.write(string.format("Requests/s: %.2f\n", summary.requests / seconds))
    end
end
