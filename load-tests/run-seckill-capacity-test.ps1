<#
.SYNOPSIS
    Open-model seckill capacity probe: holds a fixed arrival rate per step and
    builds a capacity curve so the saturation knee is visible.

.DESCRIPTION
    run-seckill-load-test.ps1 is a closed-model correctness burst: N virtual
    users fire one request each, so a slowing system simply receives requests
    more slowly and the reported req/s says nothing about capacity.

    This script instead drives k6's constant-arrival-rate executor once per
    target rate. Each step is a steady-state measurement, and the step where
    achieved rate falls behind target (or dropped iterations appear, or the
    accepted-path p95 breaks the gate) is the knee.

    Two things are reported that the burst test cannot show:
      - accepted-path latency separated from rejected-path latency, because a
        sold-out reject returns after one Redis GET while an accepted request
        also pays for the Lua mutation plus a Stream XADD;
      - consumer drain throughput, which is usually the real ceiling at
        sustained load rather than the synchronous admission path.
#>
param(
    [int[]]$Rates = @(200, 500, 1000, 1500, 2000),
    [string]$Duration = "60s",
    [ValidateRange(1, 10000)]
    [int]$WarmupRate = 50,
    [string]$WarmupDuration = "10s",
    [switch]$PreserveRateOrder,
    [int]$Users = 500,
    # Stock per voucher. Below $Users for a successful/sold-out mix; equal to
    # $Users to measure the fully accepted path. The default
    # is a 25% accept ratio: high enough to exercise the expensive path, low
    # enough that the async consumer can drain within the timeout.
    [int]$StockPerVoucher = 125,
    [ValidateRange(1, 16)]
    [int]$ConsumerConcurrency = 1,
    [int]$AppPort = 0,
    [int]$ManagementPort = 0,
    [int]$MySqlPort = 0,
    [int]$RedisPort = 0,
    [string]$ProjectName = "",
    [int]$VoucherIdBase = 9200,
    [int]$PhoneOffset = 2000000,
    [int]$DrainTimeoutSeconds = 900,
    [ValidatePattern('^[a-z0-9][a-z0-9-]*$')]
    [string]$RunLabel = "capacity",
    [string]$AppImage = "",
    # Regression gate applied to the accepted path, per step. A step that
    # breaks it is reported as FAIL but the curve still continues so the whole
    # shape stays visible.
    [int]$AcceptedP95LimitMs = 400,
    [int]$AcceptedP99LimitMs = 1000,
    [switch]$KeepEnvironment
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$projectNamePrefix = if ($ProjectName) { $ProjectName } else { "local-life-seckill-capacity" }
if ($projectNamePrefix -notmatch '^[a-z0-9][a-z0-9_-]*$' -or $projectNamePrefix.Length -gt 32) {
    throw "ProjectName must be at most 32 lowercase letters, numbers, underscores, or hyphens"
}
$runId = [guid]::NewGuid().ToString("N").Substring(0, 12)
$ProjectName = "$projectNamePrefix-$PID-$runId"

$RepoRoot = Split-Path -Parent $PSScriptRoot
$ComposePrefix = @(
    "compose",
    "-p", $ProjectName,
    "-f", (Join-Path $RepoRoot "docker-compose.yml"),
    "-f", (Join-Path $RepoRoot "load-tests/docker-compose.load.yml")
)
$PerformanceDir = Join-Path $RepoRoot "docs/performance"
$RawResultDir = Join-Path $PerformanceDir "$RunLabel-raw-$runId"
$ReportPath = Join-Path $PerformanceDir "seckill-$RunLabel-test.md"
$RunResultDir = Join-Path $PerformanceDir ".seckill-capacity-run-$runId"
$RunReportPath = Join-Path $PerformanceDir ".seckill-capacity-report-$runId.md"
$performanceRoot = [System.IO.Path]::GetFullPath($PerformanceDir).TrimEnd([System.IO.Path]::DirectorySeparatorChar) + [System.IO.Path]::DirectorySeparatorChar
foreach ($artifactPath in @($RawResultDir, $ReportPath, $RunResultDir, $RunReportPath)) {
    $absoluteArtifactPath = [System.IO.Path]::GetFullPath($artifactPath)
    if (-not $absoluteArtifactPath.StartsWith($performanceRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Performance artifact path escapes the workspace: $absoluteArtifactPath"
    }
}
if (Test-Path -LiteralPath $ReportPath) {
    throw "Report already exists: $ReportPath. Choose a different -RunLabel."
}
$MySqlRootPassword = "load_test_root_password"
$MySqlDatabase = "sky_take_out"
$RedisPassword = "load_test_redis_password"

function Invoke-Compose {
    param([string[]]$CommandArgs)

    & docker @ComposePrefix @CommandArgs
    if ($LASTEXITCODE -ne 0) {
        throw "docker compose failed: $($CommandArgs -join ' ')"
    }
}

function Invoke-MySqlScalar {
    param([string]$Sql)

    $output = $Sql | & docker @ComposePrefix exec -T mysql sh -c `
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot "$MYSQL_DATABASE" --batch --skip-column-names'
    if ($LASTEXITCODE -ne 0) {
        throw "MySQL query failed: $Sql"
    }
    return (($output | Out-String).Trim())
}

function Invoke-MySql {
    param([string]$Sql)

    # Large voucher pools exceed Windows' command-line length limit. SQL goes
    # over stdin, and the container resolves its own password from its env.
    $Sql | & docker @ComposePrefix exec -T mysql sh -c `
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot "$MYSQL_DATABASE"'
    if ($LASTEXITCODE -ne 0) {
        throw "MySQL statement failed: $Sql"
    }
}

function Invoke-RedisScalar {
    param([string[]]$CommandArgs)

    $output = & docker @ComposePrefix exec -T redis redis-cli `
        --no-auth-warning -a $RedisPassword -n 10 @CommandArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Redis command failed: $($CommandArgs -join ' ')"
    }
    return (($output | Out-String).Trim())
}

function Get-PendingCount {
    $pending = Invoke-RedisScalar @("XPENDING", "stream.orders", "g1")
    if (-not $pending) { return 0 }
    return [int](($pending -split "`r?`n")[0])
}

function Get-StreamLag {
    $groupsJson = Invoke-RedisScalar @("--json", "XINFO", "GROUPS", "stream.orders")
    $groups = @($groupsJson | ConvertFrom-Json)
    $group = @($groups | Where-Object { $_.name -eq "g1" }) | Select-Object -First 1
    if ($null -eq $group) {
        throw "Redis Stream consumer group g1 was not found"
    }
    return [int]$group.lag
}

function Get-AppPublishedPort {
    $output = & docker @ComposePrefix port app 8080
    if ($LASTEXITCODE -ne 0) {
        throw "Unable to resolve the published application port"
    }
    $line = (@($output) | Select-Object -First 1 | Out-String).Trim()
    if ($line -notmatch ':(\d+)$') {
        throw "Unexpected docker compose port output: $line"
    }
    return [int]$Matches[1]
}

function Wait-AppReady {
    param([int]$PublishedPort)

    $deadline = (Get-Date).AddMinutes(3)
    $url = "http://localhost:$PublishedPort/user/store-type/list"
    while ((Get-Date) -lt $deadline) {
        try {
            $response = Invoke-RestMethod -Method Get -Uri $url -TimeoutSec 5
            if ($response.code -eq 1) { return }
        } catch {
            Start-Sleep -Seconds 2
            continue
        }
        Start-Sleep -Seconds 2
    }
    throw "Application did not become ready: $url"
}

function Get-DurationSeconds {
    param([string]$Value)

    if ($Value -cnotmatch '^(\d+)(s|m)$') {
        throw "Duration must look like '20s' or '2m', got: $Value"
    }
    $amount = [int]$Matches[1]
    if ($Matches[2] -eq 'm') { return $amount * 60 }
    return $amount
}
function New-VoucherPool {
    param(
        [int]$IdBase,
        [int]$PoolSize,
        [int]$Stock
    )

    if ((Get-PendingCount) -ne 0) {
        throw "Cannot start a step while stream.orders still has pending messages"
    }

    $idMax = $IdBase + $PoolSize - 1
    $voucherRows = @()
    $seckillRows = @()
    for ($id = $IdBase; $id -le $idMax; $id++) {
        $voucherRows += "($id, 2, 'Capacity Test Voucher $id', 'Load test only', 'One per user', 3000, 990, 1, 1)"
        $seckillRows += "($id, $Stock, DATE_SUB(NOW(), INTERVAL 1 DAY), DATE_ADD(NOW(), INTERVAL 1 DAY))"
    }

    $sql = @"
DELETE FROM tb_voucher_order WHERE voucher_id BETWEEN $IdBase AND $idMax;
INSERT INTO tb_voucher
    (id, shop_id, title, sub_title, rules, pay_value, actual_value, type, status)
VALUES
    $($voucherRows -join ",`n    ")
ON DUPLICATE KEY UPDATE
    title = VALUES(title), status = 1, update_time = NOW();
INSERT INTO tb_seckill_voucher
    (voucher_id, stock, begin_time, end_time)
VALUES
    $($seckillRows -join ",`n    ")
ON DUPLICATE KEY UPDATE
    stock = VALUES(stock), begin_time = VALUES(begin_time),
    end_time = VALUES(end_time), update_time = NOW();
"@
    Invoke-MySql $sql

    # Fixtures bypass the admin API. Preload stock and activity metadata before
    # timing, identically for both images. Never reset stock during admission.
    $activityRows = (Invoke-MySqlScalar "SELECT voucher_id, DATE_FORMAT(begin_time, '%Y-%m-%dT%H:%i:%s'), DATE_FORMAT(end_time, '%Y-%m-%dT%H:%i:%s') FROM tb_seckill_voucher WHERE voucher_id BETWEEN $IdBase AND $idMax ORDER BY voucher_id") -split "`n"
    $stockArgs = @("MSET")
    $activityArgs = @("MSET")
    $buyerKeys = @("DEL")
    foreach ($row in $activityRows) {
        $fields = $row.Trim() -split "`t"
        if ($fields.Count -ne 3) { throw "Invalid activity fixture row" }
        $stockArgs += @("seckill:stock:$($fields[0])", [string]$Stock)
        $activityArgs += @("seckill:activity:$($fields[0])", "$($fields[1])|$($fields[2])")
        $buyerKeys += "seckill:order:$($fields[0])"
    }
    [void](Invoke-RedisScalar $buyerKeys)
    [void](Invoke-RedisScalar $stockArgs)
    [void](Invoke-RedisScalar $activityArgs)

}

function Invoke-K6Capacity {
    param(
        [int]$Rate,
        [int]$IdBase,
        [int]$PoolSize,
        [string]$SummaryPath,
        [string]$TestDuration = $Duration
    )

    # An arrival-rate executor needs enough VUs to hold the rate: at rate R and
    # latency L seconds it needs about R*L concurrent VUs. Pre-allocate for a
    # 250 ms working assumption and let k6 scale to maxVUs if latency grows.
    $preAllocated = [math]::Max(50, [int][math]::Ceiling($Rate * 0.25))
    $maxVus = [math]::Max($preAllocated * 4, 500)

    & docker @ComposePrefix @(
        "run", "--rm", "--no-deps",
        "-e", "BASE_URL=http://app:8080",
        "-e", "RATE=$Rate",
        "-e", "DURATION=$TestDuration",
        "-e", "USERS=$Users",
        "-e", "VOUCHER_ID_BASE=$IdBase",
        "-e", "VOUCHER_POOL=$PoolSize",
        "-e", "STOCK_PER_VOUCHER=$StockPerVoucher",
        "-e", "PHONE_OFFSET=$PhoneOffset",
        "-e", "LOGIN_CODE=123456",
        "-e", "PRE_ALLOCATED_VUS=$preAllocated",
        "-e", "MAX_VUS=$maxVus",
        "-e", "SUMMARY_PATH=$SummaryPath",
        "k6", "run", "--quiet", "/scripts/seckill-capacity.js"
    )
    # Exit 99 means a measured threshold was crossed. Keep the summary and
    # continue the curve; correctness and admission gates are evaluated below.
    if ($LASTEXITCODE -ne 0 -and $LASTEXITCODE -ne 99) {
        throw "k6 execution failed with exit code $LASTEXITCODE"
    }
}

function Assert-AdmissionOutcomes {
    param($Outcomes, [string]$Step)

    if ($Outcomes.duplicate -ne 0) {
        throw "$Step recorded $($Outcomes.duplicate) duplicate rejections despite unique user/voucher pairs"
    }
    if ($Outcomes.unexpected -ne 0) {
        throw "$Step recorded $($Outcomes.unexpected) unclassified responses"
    }
    if ($Outcomes.accepted + $Outcomes.outOfStock -ne $Outcomes.requests) {
        throw "$Step outcome counts do not add up: accepted=$($Outcomes.accepted) soldOut=$($Outcomes.outOfStock) requests=$($Outcomes.requests)"
    }
    if ($Outcomes.accepted -le 0) {
        throw "$Step had no accepted requests. Accepted-path latency cannot be measured."
    }
}

function Get-ManagementPublishedPort {
    $output = & docker @ComposePrefix port app 8081
    if ($LASTEXITCODE -ne 0 -or (($output | Out-String).Trim() -notmatch ':(\d+)$')) {
        throw "Unable to resolve the management port"
    }
    return [int]$Matches[1]
}

function Start-CapacitySampler {
    param([int]$IdBase, [int]$PoolSize, [string]$SamplePath, [string]$StopPath)
    $python = (Get-Command python -ErrorAction Stop).Source
    $sampler = Join-Path $PSScriptRoot "sample-capacity.py"
    $arguments = '"{0}" --project "{1}" --port {2} --base {3} --pool {4} --output "{5}" --stop "{6}"' -f `
        $sampler, $ProjectName, $managementPublishedPort, $IdBase, $PoolSize, $SamplePath, $StopPath
    return Start-Process -FilePath $python -ArgumentList $arguments -WindowStyle Hidden -PassThru `
        -RedirectStandardError "$SamplePath.stderr.log" -RedirectStandardOutput "$SamplePath.stdout.log"
}

function Stop-CapacitySampler {
    if ($null -ne $samplerProcess) {
        Set-Content -LiteralPath $samplerStopPath -Value "stop"
        if (-not $samplerProcess.WaitForExit(20000)) {
            $samplerProcess.Kill()
            throw "Capacity sampler did not stop; inspect its raw samples"
        }
    }
}

function Wait-PoolDrained {
    param(
        [int]$IdBase,
        [int]$PoolSize,
        [int]$ExpectedOrders
    )

    $idMax = $IdBase + $PoolSize - 1
    $stopwatch = [System.Diagnostics.Stopwatch]::StartNew()
    $deadline = (Get-Date).AddSeconds($DrainTimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        $orders = [int](Invoke-MySqlScalar `
            "SELECT COUNT(*) FROM tb_voucher_order WHERE voucher_id BETWEEN $IdBase AND $idMax")
        if ($orders -eq $ExpectedOrders -and (Get-PendingCount) -eq 0 -and (Get-StreamLag) -eq 0) {
            $stopwatch.Stop()
            return $stopwatch.Elapsed.TotalSeconds
        }
        Start-Sleep -Milliseconds 500
    }
    throw "Voucher pool $IdBase-$idMax did not drain within $DrainTimeoutSeconds seconds"
}

function Assert-PoolConsistency {
    param(
        [int]$IdBase,
        [int]$PoolSize,
        [int]$Stock,
        [int]$AcceptedByK6
    )

    $idMax = $IdBase + $PoolSize - 1

    $orders = [int](Invoke-MySqlScalar `
        "SELECT COUNT(*) FROM tb_voucher_order WHERE voucher_id BETWEEN $IdBase AND $idMax")

    # One aggregate query instead of one per voucher: counts vouchers that either
    # oversold or recorded the same user twice.
    $badVouchers = [int](Invoke-MySqlScalar @"
SELECT COUNT(*) FROM (
    SELECT voucher_id, COUNT(*) AS c, COUNT(DISTINCT user_id) AS d
    FROM tb_voucher_order
    WHERE voucher_id BETWEEN $IdBase AND $idMax
    GROUP BY voucher_id
    HAVING c > $Stock OR d <> c
) AS violations;
"@)

    # Inventory conservation per voucher: MySQL stock plus persisted orders must
    # still equal the initial stock.
    $badInventory = [int](Invoke-MySqlScalar @"
SELECT COUNT(*) FROM tb_seckill_voucher s
LEFT JOIN (
    SELECT voucher_id, COUNT(*) AS c
    FROM tb_voucher_order
    WHERE voucher_id BETWEEN $IdBase AND $idMax
    GROUP BY voucher_id
) o ON o.voucher_id = s.voucher_id
WHERE s.voucher_id BETWEEN $IdBase AND $idMax
  AND s.stock + COALESCE(o.c, 0) <> $Stock;
"@)

    $distinctUsers = [int](Invoke-MySqlScalar `
        "SELECT COUNT(DISTINCT CONCAT(voucher_id, ':', user_id)) FROM tb_voucher_order WHERE voucher_id BETWEEN $IdBase AND $idMax")

    # Every fixture stock key was preloaded. A missing key is a consistency
    # failure, even if that voucher received no traffic.
    $lua = "local b=tonumber(ARGV[1]) local n=tonumber(ARGV[2]) local full=tonumber(ARGV[3]) " +
           "local st=0 local bu=0 local miss=0 " +
           "for i=0,n-1 do local id=b+i local s=redis.call('get','seckill:stock:'..id) " +
           "if s==false then miss=miss+1 else st=st+tonumber(s) end " +
           "bu=bu+redis.call('scard','seckill:order:'..id) end return {st,bu,miss}"
    $redisStateJson = Invoke-RedisScalar @(
        "--json", "EVAL", $lua, "0", "$IdBase", "$PoolSize", "$Stock")
    $redisState = @($redisStateJson | ConvertFrom-Json)
    if ($redisState.Count -lt 3) {
        throw "Unexpected Redis EVAL output: $redisStateJson"
    }
    $redisStockSum = [int]$redisState[0]
    $redisBuyerSum = [int]$redisState[1]
    $redisMissing = [int]$redisState[2]

    $pending = Get-PendingCount
    $lag = Get-StreamLag
    $deadLetters = [int](Invoke-RedisScalar @("XLEN", "stream.orders.dlq"))

    $checks = [ordered]@{
        k6_accepted_matches_orders = $orders -eq $AcceptedByK6
        no_oversell_or_duplicate_per_voucher = $badVouchers -eq 0
        mysql_inventory_conserved = $badInventory -eq 0
        no_duplicate_user_voucher_pair = $distinctUsers -eq $orders
        # Redis decrements stock at admission time and every accepted request
        # eventually persists, so after a full drain the pool-wide sums line up.
        redis_inventory_conserved = ($redisStockSum + $orders) -eq ($Stock * $PoolSize)
        redis_stock_keys_present = $redisMissing -eq 0
        redis_buyers_match_orders = $redisBuyerSum -eq $orders
        stream_pending_zero = $pending -eq 0
        stream_lag_zero = $lag -eq 0
        dead_letter_zero = $deadLetters -eq 0
    }
    $failed = @($checks.GetEnumerator() | Where-Object { -not $_.Value })
    if ($failed.Count -gt 0) {
        throw "Pool consistency failed for vouchers $IdBase-$idMax`: $($failed.Name -join ', ')"
    }

    return [pscustomobject]@{
        Orders = $orders
        RedisStockRemaining = $redisStockSum
        RedisBuyers = $redisBuyerSum
        MissingStockKeys = $redisMissing
        DeadLetters = $deadLetters
    }
}
function Write-CapacityReport {
    param(
        [object[]]$Results,
        [string]$OutputPath
    )

    $processor = Get-CimInstance Win32_Processor | Select-Object -First 1
    $computer = Get-CimInstance Win32_ComputerSystem
    $os = Get-CimInstance Win32_OperatingSystem
    $dockerVersion = (& docker version --format '{{.Server.Version}}' | Out-String).Trim()

    $rows = foreach ($r in $Results) {
        "| $($r.TargetRate) | $($r.AchievedRate) | $($r.Dropped) | $($r.Requests) | $($r.Accepted) | $($r.SoldOut) | $($r.AcceptedP95Ms) | $($r.AcceptedP99Ms) | $($r.RejectedP95Ms) | $($r.OutstandingAtEnd) | $($r.MaxLag) | $($r.ConsumerRateDuringLoad) | $($r.DrainSeconds) | $($r.Gate) |"
    }
    $poolRows = foreach ($r in $Results) {
        "| $($r.TargetRate) | $($r.PoolSize) | $($r.PoolSize * $StockPerVoucher) |"
    }

    # The knee is the first step that either could not hold its target rate or
    # broke the accepted-path latency gate.
    $knee = @($Results | Where-Object { $_.Gate -ne "PASS" }) | Select-Object -First 1
    $kneeText = if ($knee) {
        "First step to miss the gate: **$($knee.TargetRate)/s** ($($knee.GateReason)). " +
        "This is an admission threshold crossing in this run, not a proven sustainable order-processing capacity."
    } else {
        "Every measured step passed the admission gate. This run has not located the admission saturation point; inspect backlog before claiming sustainable capacity."
    }

    $consumerCeiling = @($Results | Sort-Object -Property { [double]$_.ConsumerRateDuringLoad } -Descending |
        Select-Object -First 1)
    $consumerText = if ($consumerCeiling.Count -gt 0) {
        "Highest observed consumer throughput during load was **$($consumerCeiling[0].ConsumerRateDuringLoad) orders/s** " +
        "(step $($consumerCeiling[0].TargetRate)/s)."
    } else { "" }

    $report = @"
# Seckill Capacity Test Report

Generated: $(Get-Date -Format "yyyy-MM-dd HH:mm:ss K")

## Scope

Open-model probe of the authenticated seckill admission request. Each step
holds a fixed arrival rate for $Duration using k6's ``constant-arrival-rate``
executor, so a system that slows down produces dropped iterations and a lower
achieved rate instead of quietly receiving fewer requests. This is the
difference from [the burst report](seckill-load-test.md), which is a
closed-model correctness test and whose req/s figure is an arrival rate, not a
capacity measurement.

Every iteration is mapped to a unique (user, voucher) pair, so a repeat purchase
can never be caused by the test itself; any duplicate rejection is a real
defect and fails the run.

## Environment

- Host OS: Windows $($os.Version)
- CPU: $($processor.Name) ($($processor.NumberOfCores) cores / $($processor.NumberOfLogicalProcessors) logical processors)
- Memory: $([math]::Round($computer.TotalPhysicalMemory / 1GB, 1)) GB
- Docker Engine: $dockerVersion
- Application runtime: Java 17 container (exact image ID in environment.json)
- Docker VM allocation: $($dockerInfo.NCPU) vCPUs, $([math]::Round($dockerInfo.MemTotal / 1GB, 2)) GiB RAM
- Warm-up: separate $WarmupDuration, $WarmupRate-request/s scenario, drained and checked before measurement
- MySQL: 8.0 container / Redis: 7 Alpine container / k6: 0.54.0 container
- User pool: $Users pre-authenticated users; login excluded from all metrics
- Stock per voucher: $StockPerVoucher (target accept ratio
  $([math]::Round(100.0 * $StockPerVoucher / $Users, 1))% of requests)
- Redis Stream consumer concurrency: $ConsumerConcurrency (distinct identities in group g1)
- Topology: load generator shares the host with the application, MySQL and
  Redis, so at the highest steps k6 itself competes for CPU. These are not
  production capacity claims.

## Capacity Curve

| Target rate (/s) | Achieved (/s) | Dropped | Requests | Accepted | Sold out | Accepted P95 (ms) | Accepted P99 (ms) | Rejected P95 (ms) | Outstanding after run | Max sampled lag | Consumer during load (orders/s) | Extra drain (s) | Admission gate |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | :---: |
$($rows -join "`n")

Admission gate: accepted-path P95 < ${AcceptedP95LimitMs}ms, P99 < ${AcceptedP99LimitMs}ms,
achieved rate within 5% of target, and zero dropped iterations.
Correctness is checked separately after all accepted orders drain. An admission
PASS does not establish sustainable capacity when the queue keeps growing.

$kneeText

### Voucher Pool Per Step

Each step gets its own voucher range, sized so that every (user, voucher) pair
it consumes is unique and every voucher in the range receives traffic.

| Target rate (/s) | Vouchers | Total stock |
| ---: | ---: | ---: |
$($poolRows -join "`n")

## Where The Ceiling Actually Is

$consumerText

Accepted-path and rejected-path latency are reported separately on purpose. A
sold-out rejection exits after one Redis ``GET`` inside the Lua script,
while an accepted request also mutates stock, adds to the buyer set, writes an
order status hash and publishes to ``stream.orders``. Averaging the two
understates the cost of the successful path. Work before Lua depends on the
application image: the original implementation queried MySQL and attempted stock
SETNX on each valid admission; the activity-cache implementation reads Redis
metadata (with a MySQL fallback on a cache miss) and does not initialize stock
on the request path. Both allocate an order ID. Consult the image ID, the
activity-sql files, and the comparison report when interpreting these results.

Consumer throughput during load uses the delta of the created-record counter
between the first and last in-window telemetry samples. Extra drain time is
measured after the post-run database/lag snapshot, with roughly 500ms polling
plus Docker CLI overhead. Outstanding counts are sampled a few seconds after
the final HTTP response. Raw timestamps show the observation delay.

The previous formula (all accepted orders / extra drain seconds) was invalid
because many orders had already committed during the request window. The raw
results now use only remaining orders for that post-run rate, and also record
full-run completion throughput. Five-second samples are approximate and add
some monitoring overhead. Runs use one hot voucher at a time and move to the
next voucher after $Users attempts; the success/rejection mix is bursty within
each voucher window, rather than evenly interleaved.

## Consistency Checks

Every step must satisfy all of these after its pool drains:

- k6 accepted count = orders persisted across the voucher pool
- no voucher exceeded its stock, and no voucher recorded the same user twice
- MySQL stock + persisted orders = initial stock, per voucher
- Redis stock remaining + persisted orders = pool-wide initial stock
- Redis buyer-set total = persisted orders
- Redis Stream pending = 0, consumer-group lag = 0, DLQ length = 0
- zero duplicate rejections and zero unclassified responses

## Reproduce

Choose a fresh run label for each replay to keep earlier reports intact.

    pwsh -NoProfile -Command '& ./load-tests/run-seckill-capacity-test.ps1 -Rates @($($Rates -join ',')) -Duration $Duration -Users $Users -StockPerVoucher $StockPerVoucher -ConsumerConcurrency $ConsumerConcurrency -WarmupRate $WarmupRate -WarmupDuration $WarmupDuration -RunLabel $RunLabel-replay$(if ($PreserveRateOrder) { " -PreserveRateOrder" })$(if ($AppImage) { " -AppImage $AppImage" })'

Useful switches:

    -Rates 500,1000,1500,2000     # probe further out
    -Duration 60s                 # longer steady state per step
    -StockPerVoucher 250          # raise the accept ratio (more async load)
    -KeepEnvironment              # leave the stack up for inspection

Raw k6 summaries, five-second samples, environment and incremental results:
``docs/performance/$(Split-Path -Leaf $RawResultDir)/``.
Python 3 is required for the standard-library telemetry sampler.
"@
    Set-Content -LiteralPath $OutputPath -Value $report -Encoding utf8
}
if ($Rates.Count -eq 0 -or @($Rates | Where-Object { $_ -le 0 }).Count -gt 0) {
    throw "Rates must be positive integers"
}
if (@($Rates | Sort-Object -Unique).Count -ne $Rates.Count) {
    throw "Rates must be unique"
}
if ($Users -le 1) { throw "Users must be greater than 1" }
if ($StockPerVoucher -le 0) { throw "StockPerVoucher must be a positive integer" }
if ($StockPerVoucher -gt $Users) {
    throw "StockPerVoucher must not exceed Users"
}
if ($VoucherIdBase -le 1) { throw "VoucherIdBase must be greater than 1" }

$durationSeconds = Get-DurationSeconds -Value $Duration
$warmupSeconds = Get-DurationSeconds -Value $WarmupDuration
if ($durationSeconds -le 0 -or $warmupSeconds -le 0) { throw "Test and warmup durations must be positive" }
if (-not $PreserveRateOrder) { $Rates = @($Rates | Sort-Object) }

# Each iteration consumes one (user, voucher) pair and a pair is never reused,
# so a step needs rate*duration <= users*pool. Sizing per step rather than
# globally means every voucher in a step's pool actually receives traffic,
# which keeps the pool-wide consistency sums tight.
$stepPlans = @()
$idCursor = $VoucherIdBase
foreach ($rate in $Rates) {
    $poolSize = [int][math]::Ceiling(($rate * $durationSeconds) / $Users)
    if ($poolSize -lt 1) { $poolSize = 1 }
    $stepPlans += [pscustomobject]@{
        Rate = $rate
        PoolSize = $poolSize
        IdBase = $idCursor
    }
    $idCursor += $poolSize
}

Write-Host "Capacity probe plan" -ForegroundColor Cyan
Write-Host "  rates:      $($Rates -join ', ') req/s" -ForegroundColor DarkGray
Write-Host "  duration:   $Duration per step" -ForegroundColor DarkGray
Write-Host "  warmup:     $WarmupRate req/s for $WarmupDuration" -ForegroundColor DarkGray
Write-Host "  users:      $Users" -ForegroundColor DarkGray
Write-Host "  stock:      $StockPerVoucher per voucher (accept mix ~$([math]::Round(100.0 * $StockPerVoucher / $Users, 1))%)" -ForegroundColor DarkGray
foreach ($plan in $stepPlans) {
    Write-Host ("  {0,5}/s -> {1,3} vouchers, ids {2}-{3}" -f `
        $plan.Rate, $plan.PoolSize, $plan.IdBase, ($plan.IdBase + $plan.PoolSize - 1)) -ForegroundColor DarkGray
}

$environmentValues = [ordered]@{
    APP_PORT = [string]$AppPort
    MANAGEMENT_PORT = [string]$ManagementPort
    MYSQL_PORT = [string]$MySqlPort
    REDIS_PORT = [string]$RedisPort
    KAFKA_PORT = "0"
    MYSQL_ROOT_PASSWORD = $MySqlRootPassword
    MYSQL_DATABASE = $MySqlDatabase
    MYSQL_USER = "sky"
    MYSQL_PASSWORD = "load_test_app_password"
    REDIS_PASSWORD = $RedisPassword
    SKY_JWT_ADMIN_SECRET = "load-test-admin-secret-at-least-32-characters"
    SKY_JWT_USER_SECRET = "load-test-user-secret-at-least-32-characters"
    SKY_AUTH_FIXED_LOGIN_CODE = "123456"
    SKY_SECKILL_CONSUMER_NAME = "capacity-test-consumer"
    SKY_SECKILL_CONSUMER_CONCURRENCY = [string]$ConsumerConcurrency
    K6_RESULTS_DIR = "./docs/performance/.seckill-capacity-run-$runId"
}
$previousEnvironment = @{}
foreach ($name in $environmentValues.Keys) {
    $previousEnvironment[$name] = [Environment]::GetEnvironmentVariable(
        $name, [EnvironmentVariableTarget]::Process)
}

$results = @()
$composeStarted = $false
$runError = $null
$samplerProcess = $null
$samplerStopPath = $null
$imageOverridePath = $null
try {
    New-Item -ItemType Directory -Force -Path $PerformanceDir | Out-Null
    New-Item -ItemType Directory -Path $RunResultDir | Out-Null
    foreach ($name in $environmentValues.Keys) {
        [Environment]::SetEnvironmentVariable(
            $name, $environmentValues[$name], [EnvironmentVariableTarget]::Process)
    }

    & docker info *> $null
    if ($LASTEXITCODE -ne 0) {
        throw "Docker is not available. Start Docker Desktop and retry."
    }

    if ($AppImage) {
        $override = "services:`n  app:`n    image: $(ConvertTo-Json -InputObject $AppImage -Compress)"
        $imageOverridePath = (New-Item -Path $env:TEMP -Name "seckill-capacity-image-$runId.yml" -ItemType File -Value $override).FullName
        $ComposePrefix += @("-f", $imageOverridePath)
    }

    Write-Host "`nCompose project: $ProjectName" -ForegroundColor DarkGray
    $composeStarted = $true
    $buildOption = if ($AppImage) { "--no-build" } else { "--build" }
    Invoke-Compose @("up", "-d", $buildOption, "mysql", "redis", "app")
    $publishedAppPort = Get-AppPublishedPort
    $managementPublishedPort = Get-ManagementPublishedPort
    Wait-AppReady -PublishedPort $publishedAppPort
    [void](Invoke-RedisScalar @("DEL", "stream.orders.dlq"))

    # Warm up the full admission/persistence path on its own voucher range.
    $warmupPool = [int][math]::Ceiling(($WarmupRate * $warmupSeconds) / [double]$Users)
    $warmupBase = $idCursor + 100
    New-VoucherPool -IdBase $warmupBase -PoolSize $warmupPool -Stock $StockPerVoucher
    Invoke-K6Capacity -Rate $WarmupRate -IdBase $warmupBase -PoolSize $warmupPool `
        -TestDuration $WarmupDuration -SummaryPath "/results/k6-warmup.json"
    $warmup = Get-Content -Raw (Join-Path $RunResultDir "k6-warmup.json") | ConvertFrom-Json
    Assert-AdmissionOutcomes -Outcomes $warmup.outcomes -Step "Warmup"
    [void](Wait-PoolDrained -IdBase $warmupBase -PoolSize $warmupPool -ExpectedOrders $warmup.outcomes.accepted)
    [void](Assert-PoolConsistency -IdBase $warmupBase -PoolSize $warmupPool -Stock $StockPerVoucher -AcceptedByK6 $warmup.outcomes.accepted)

    $dockerInfo = (& docker info --format '{{json .}}' | Out-String) | ConvertFrom-Json
    $redisConsumers = @((Invoke-RedisScalar @("--json", "XINFO", "CONSUMERS", "stream.orders", "g1")) | ConvertFrom-Json)
    if ($redisConsumers.Count -ne $ConsumerConcurrency) {
        throw "Expected $ConsumerConcurrency Redis consumers, found $($redisConsumers.Count)"
    }
    foreach ($scriptFile in @('seckill-capacity.js', 'run-seckill-capacity-test.ps1', 'sample-capacity.py')) {
        Copy-Item -LiteralPath (Join-Path $PSScriptRoot $scriptFile) -Destination $RunResultDir
    }
    [ordered]@{
        capturedAt = (Get-Date -Format o)
        gitHead = (& git rev-parse HEAD | Out-String).Trim()
        dirtyFiles = @(& git status --short)
        dockerCpus = $dockerInfo.NCPU
        dockerMemoryBytes = $dockerInfo.MemTotal
        appImageId = ((& docker @ComposePrefix images -q app | Out-String).Trim())
        duration = $Duration
        rates = $Rates
        warmupRate = $WarmupRate
        warmupDuration = $WarmupDuration
        preserveRateOrder = [bool]$PreserveRateOrder
        users = $Users
        stockPerVoucher = $StockPerVoucher
        consumerConcurrency = $ConsumerConcurrency
        redisConsumers = $redisConsumers
        acceptedP95LimitMs = $AcceptedP95LimitMs
        acceptedP99LimitMs = $AcceptedP99LimitMs
    } | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $RunResultDir "environment.json") -Encoding utf8

    for ($index = 0; $index -lt $stepPlans.Count; $index++) {
        $plan = $stepPlans[$index]
        $rate = $plan.Rate
        $poolSize = $plan.PoolSize
        # A fresh voucher range per step keeps steps fully independent: no stale
        # Redis stock, no buyer set carried over from the previous rate.
        $idBase = $plan.IdBase

        Write-Host "`nStep $($index + 1)/$($stepPlans.Count): rate=$rate/s vouchers=$idBase-$($idBase + $poolSize - 1)" -ForegroundColor Cyan
        New-VoucherPool -IdBase $idBase -PoolSize $poolSize -Stock $StockPerVoucher

        $activitySqlBefore = Invoke-MySqlScalar "SELECT COALESCE(SUM(COUNT_STAR),0) FROM performance_schema.events_statements_summary_by_digest WHERE SCHEMA_NAME='$MySqlDatabase' AND DIGEST_TEXT LIKE 'SELECT * FROM %tb_seckill_voucher%WHERE%voucher_id%'"
        $samplePath = Join-Path $RunResultDir "samples-$rate.jsonl"
        $samplerStopPath = Join-Path $RunResultDir "sampler-$rate.stop"
        $samplerProcess = Start-CapacitySampler -IdBase $idBase -PoolSize $poolSize -SamplePath $samplePath -StopPath $samplerStopPath

        $summaryName = "k6-capacity-$rate.json"
        Invoke-K6Capacity -Rate $rate -IdBase $idBase -PoolSize $poolSize `
            -SummaryPath "/results/$summaryName"

        $activitySqlAfter = Invoke-MySqlScalar "SELECT COALESCE(SUM(COUNT_STAR),0) FROM performance_schema.events_statements_summary_by_digest WHERE SCHEMA_NAME='$MySqlDatabase' AND DIGEST_TEXT LIKE 'SELECT * FROM %tb_seckill_voucher%WHERE%voucher_id%'"
        @{ before = $activitySqlBefore; after = $activitySqlAfter; delta = ([long]$activitySqlAfter - [long]$activitySqlBefore) } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $RunResultDir "activity-sql-$rate.json") -Encoding utf8
        $summary = Get-Content -Raw (Join-Path $RunResultDir $summaryName) | ConvertFrom-Json
        Assert-AdmissionOutcomes -Outcomes $summary.outcomes -Step "Step $rate/s"
        $accepted = [int]$summary.outcomes.accepted
        $requests = [int]$summary.outcomes.requests
        $soldOut = [int]$summary.outcomes.outOfStock
        $dropped = [int]$summary.derived.droppedIterations
        $achieved = [double]$summary.derived.achievedRatePerSecond

        $idMax = $idBase + $poolSize - 1
        $ordersAtEnd = [int](Invoke-MySqlScalar "SELECT COUNT(*) FROM tb_voucher_order WHERE voucher_id BETWEEN $idBase AND $idMax")
        $lagAtEnd = Get-StreamLag
        $drainSeconds = Wait-PoolDrained -IdBase $idBase -PoolSize $poolSize -ExpectedOrders $accepted
        $completedAtMs = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        $consistency = Assert-PoolConsistency -IdBase $idBase -PoolSize $poolSize `
            -Stock $StockPerVoucher -AcceptedByK6 $accepted
        Stop-CapacitySampler
        $samplerProcess = $null
        $samples = @(Get-Content -LiteralPath $samplePath | ForEach-Object { $_ | ConvertFrom-Json })
        $goodSamples = @($samples | Where-Object { $null -eq $_.PSObject.Properties['error'] })
        if ($goodSamples.Count -lt 2) { throw "Insufficient telemetry samples for step $rate" }
        $maxLag = ($goodSamples | Measure-Object -Property lag -Maximum).Maximum
        $activeSamples = @($goodSamples | Where-Object { $_.timestampMs -ge $summary.derived.startedAtMs -and $_.timestampMs -le $summary.derived.completedAtMs })
        $consumerRate = 0.0
        if ($activeSamples.Count -ge 2) {
            $firstSample = $activeSamples[0]
            $lastSample = $activeSamples[-1]
            $consumerRate = ($lastSample.created - $firstSample.created) / (($lastSample.timestampMs - $firstSample.timestampMs) / 1000.0)
        }

        $acceptedP95 = [double]$summary.latency.acceptedP95Ms
        $acceptedP99 = [double]$summary.latency.acceptedP99Ms
        $gateReasons = @()
        if ($acceptedP95 -ge $AcceptedP95LimitMs) {
            $gateReasons += "accepted P95 $([math]::Round($acceptedP95,1))ms >= ${AcceptedP95LimitMs}ms"
        }
        if ($acceptedP99 -ge $AcceptedP99LimitMs) {
            $gateReasons += "accepted P99 $([math]::Round($acceptedP99,1))ms >= ${AcceptedP99LimitMs}ms"
        }
        if ($achieved -lt ($rate * 0.95)) {
            $gateReasons += "achieved $([math]::Round($achieved,1))/s below 95% of target"
        }
        if ($dropped -gt 0) {
            $gateReasons += "$dropped dropped iterations"
        }

        # Count only orders still outstanding at the post-run snapshot. Orders
        # already committed during the request window do not belong in this numerator.
        $drainRate = if ($drainSeconds -gt 0) { [math]::Round(($accepted - $ordersAtEnd) / $drainSeconds, 1) } else { 0 }
        $results += [pscustomobject]@{
            TargetRate = $rate
            PoolSize = $poolSize
            AchievedRate = [math]::Round($achieved, 1)
            Dropped = $dropped
            Requests = $requests
            Accepted = $accepted
            SoldOut = $soldOut
            AcceptedP95Ms = [math]::Round($acceptedP95, 1)
            AcceptedP99Ms = [math]::Round($acceptedP99, 1)
            RejectedP95Ms = [math]::Round([double]$summary.latency.rejectedP95Ms, 1)
            DrainSeconds = [math]::Round($drainSeconds, 2)
            DrainRate = $drainRate
            ConsumerRateDuringLoad = [math]::Round($consumerRate, 1)
            CompletionRate = [math]::Round($accepted / (($completedAtMs - $summary.derived.startedAtMs) / 1000.0), 1)
            OrdersAtEnd = $ordersAtEnd
            OutstandingAtEnd = $accepted - $ordersAtEnd
            LagAtEnd = $lagAtEnd
            MaxLag = $maxLag
            TelemetryErrors = @($samples | Where-Object { $null -ne $_.PSObject.Properties['error'] }).Count
            Consistency = "PASS"
            Gate = if ($gateReasons.Count -eq 0) { "PASS" } else { "FAIL" }
            GateReason = ($gateReasons -join "; ")
        }

        $last = $results[-1]
        $results | ConvertTo-Json -Depth 6 | Set-Content (Join-Path $RunResultDir "results.json") -Encoding utf8
        $colour = if ($last.Gate -eq "PASS") { "Green" } else { "Yellow" }
        Write-Host ("  achieved=$($last.AchievedRate)/s accepted=$accepted sold_out=$soldOut " +
            "acc_p95=$($last.AcceptedP95Ms)ms drain=$($last.DrainSeconds)s " +
            "($drainRate orders/s) missing_stock_keys=$($consistency.MissingStockKeys) => $($last.Gate)") -ForegroundColor $colour
        if ($last.Gate -eq "FAIL") {
            Write-Host "  gate: $($last.GateReason)" -ForegroundColor Yellow
        }
    }

    Write-CapacityReport -Results $results -OutputPath $RunReportPath

    # Refuse to replace destinations created by a concurrent run after preflight.
    [System.IO.Directory]::Move($RunResultDir, $RawResultDir)
    [System.IO.File]::Move($RunReportPath, $ReportPath)

    $failedSteps = @($results | Where-Object { $_.Gate -ne "PASS" })
    if ($failedSteps.Count -eq 0) {
        Write-Host "`nAll steps passed the admission gate; inspect backlog separately. Report: $ReportPath" -ForegroundColor Green
    } else {
        Write-Host "`nKnee found at $($failedSteps[0].TargetRate)/s. Report: $ReportPath" -ForegroundColor Yellow
    }
} catch {
    $runError = $_
} finally {
    if ($null -ne $samplerProcess) {
        try { Stop-CapacitySampler } catch { Write-Warning $_.Exception.Message }
    }
    if ($composeStarted -and -not $KeepEnvironment) {
        try {
            Invoke-Compose @("down", "-v", "--remove-orphans")
        } catch {
            if ($null -eq $runError) { $runError = $_ }
            else { Write-Warning "Environment cleanup also failed: $($_.Exception.Message)" }
        }
    }

    if ($imageOverridePath -and -not $KeepEnvironment) {
        try { Remove-Item -LiteralPath $imageOverridePath }
        catch { Write-Warning "Unable to remove $imageOverridePath`: $($_.Exception.Message)" }
    }
    if (Test-Path -LiteralPath $RunResultDir) {
        Write-Warning "Temporary results retained for debugging: $RunResultDir"
    }
    if (Test-Path -LiteralPath $RunReportPath) {
        Write-Warning "Unpublished report retained at $RunReportPath"
    }

    foreach ($name in $environmentValues.Keys) {
        [Environment]::SetEnvironmentVariable(
            $name, $previousEnvironment[$name], [EnvironmentVariableTarget]::Process)
    }
}

if ($null -ne $runError) {
    throw $runError
}
