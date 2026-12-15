import http from 'k6/http';
import exec from 'k6/execution';
import { check, fail } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';

// Open-model capacity probe. Unlike seckill.js (a closed-model correctness
// burst), this script holds a fixed *arrival rate* so that a slowing system
// shows up as queued or dropped iterations instead of silently receiving
// fewer requests. One invocation measures one steady-state rate; the runner
// invokes it repeatedly to build a capacity curve and locate the knee.
const BASE_URL = (__ENV.BASE_URL || 'http://app:8080').replace(/\/$/, '');
const RATE = Number.parseInt(__ENV.RATE || '200', 10);
const DURATION = __ENV.DURATION || '30s';
const USERS = Number.parseInt(__ENV.USERS || '500', 10);
const VOUCHER_ID_BASE = Number.parseInt(__ENV.VOUCHER_ID_BASE || '9200', 10);
const VOUCHER_POOL = Number.parseInt(__ENV.VOUCHER_POOL || '20', 10);
const PHONE_OFFSET = Number.parseInt(__ENV.PHONE_OFFSET || '2000000', 10);
const LOGIN_CODE = __ENV.LOGIN_CODE || '123456';
const LOGIN_BATCH_SIZE = Number.parseInt(__ENV.LOGIN_BATCH_SIZE || '50', 10);
const PRE_ALLOCATED_VUS = Number.parseInt(__ENV.PRE_ALLOCATED_VUS || '200', 10);
const MAX_VUS = Number.parseInt(__ENV.MAX_VUS || '1500', 10);
const STOCK_PER_VOUCHER = Number.parseInt(__ENV.STOCK_PER_VOUCHER || '125', 10);
// Kept lenient by default so a probe past saturation still completes and the
// runner can plot the whole curve; the runner enforces the real regression gate.
const P95_LIMIT = Number.parseInt(__ENV.P95_LIMIT_MS || '2000', 10);
const P99_LIMIT = Number.parseInt(__ENV.P99_LIMIT_MS || '5000', 10);

const admissionRequests = new Counter('admission_requests');
const admissionAccepted = new Counter('admission_accepted');
const admissionOutOfStock = new Counter('admission_out_of_stock');
const admissionDuplicate = new Counter('admission_duplicate');
const admissionUnexpected = new Counter('admission_unexpected');
const admissionHttpSuccess = new Rate('admission_http_success');
const admissionClassified = new Rate('admission_classified');
// Latency is split by outcome on purpose: the accepted path pays for the full
// Lua admission plus a Stream XADD, while a sold-out reject returns after one
// GET. Averaging them together hides the cost that actually matters.
const acceptedDuration = new Trend('admission_accepted_duration', true);
const rejectedDuration = new Trend('admission_rejected_duration', true);
const allDuration = new Trend('admission_duration', true);
// Diagnostics exclude setup/login and do not change the admission gate.
const admissionBlocked = new Trend('admission_blocked_duration', true);
const admissionConnecting = new Trend('admission_connecting_duration', true);
const admissionWall = new Trend('admission_wall_duration', true);
const admissionFirst5s = new Trend('admission_first5s_duration', true);
const admissionLater = new Trend('admission_later_duration', true);
const globalIndex = new Trend('admission_global_index');
const requestStartedAt = new Trend('admission_started_at_ms');
const requestCompletedAt = new Trend('admission_completed_at_ms');

export const options = {
  setupTimeout: '15m',
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],
  scenarios: {
    seckill_capacity: {
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: PRE_ALLOCATED_VUS,
      maxVUs: MAX_VUS,
    },
  },
  thresholds: {
    admission_http_success: ['rate==1'],
    admission_classified: ['rate==1'],
    // The (user, voucher) pairing below guarantees each pair is attempted at
    // most once, so any duplicate rejection is a real defect, not test noise.
    admission_duplicate: ['count==0'],
    admission_unexpected: ['count==0'],
    admission_accepted_duration: [`p(95)<${P95_LIMIT}`, `p(99)<${P99_LIMIT}`],
  },
};

function phoneFor(index) {
  const suffix = PHONE_OFFSET + index;
  if (suffix < 0 || suffix > 99999999) {
    fail(`Phone suffix is outside the supported range: ${suffix}`);
  }
  return `139${String(suffix).padStart(8, '0')}`;
}

function parseBusinessResponse(response, operation) {
  if (response.status !== 200) {
    fail(`${operation} returned HTTP ${response.status}: ${response.body}`);
  }

  let payload;
  try {
    payload = response.json() || {};
  } catch (error) {
    fail(`${operation} returned invalid JSON: ${response.body}`);
  }
  if (payload.code !== 1) {
    fail(`${operation} failed: ${payload.msg || response.body}`);
  }
  return payload;
}

function durationSeconds(value) {
  const match = /^(\d+)(s|m)$/.exec(value);
  if (!match) {
    fail(`DURATION must look like "30s" or "5m", got: ${value}`);
  }
  return match[2] === 'm' ? Number(match[1]) * 60 : Number(match[1]);
}

export function setup() {
  const expectedIterations = RATE * durationSeconds(DURATION);
  const pairCapacity = USERS * VOUCHER_POOL;
  if (expectedIterations > pairCapacity) {
    fail(
      `Pair pool is too small: rate*duration=${expectedIterations} exceeds ` +
      `USERS*VOUCHER_POOL=${pairCapacity}. Raise USERS or VOUCHER_POOL, ` +
      'otherwise a (user, voucher) pair would repeat and be rejected as a duplicate.',
    );
  }

  const tokens = new Array(USERS);
  for (let start = 0; start < USERS; start += LOGIN_BATCH_SIZE) {
    const end = Math.min(start + LOGIN_BATCH_SIZE, USERS);
    const codeRequests = [];
    for (let index = start; index < end; index += 1) {
      codeRequests.push({
        method: 'POST',
        url: `${BASE_URL}/user/user/code?phone=${encodeURIComponent(phoneFor(index))}`,
        params: { tags: { endpoint: 'login-code' } },
      });
    }
    http.batch(codeRequests).forEach((response, batchIndex) => {
      parseBusinessResponse(response, `Send login code for user ${start + batchIndex}`);
    });

    const loginRequests = [];
    for (let index = start; index < end; index += 1) {
      loginRequests.push({
        method: 'POST',
        url: `${BASE_URL}/user/user/login`,
        body: JSON.stringify({ phone: phoneFor(index), code: LOGIN_CODE }),
        params: {
          headers: { 'Content-Type': 'application/json' },
          tags: { endpoint: 'login' },
        },
      });
    }
    http.batch(loginRequests).forEach((response, batchIndex) => {
      const payload = parseBusinessResponse(response, `Login user ${start + batchIndex}`);
      const token = payload.data && payload.data.token;
      if (!token) {
        fail(`Login user ${start + batchIndex} returned no token`);
      }
      tokens[start + batchIndex] = token;
    });
  }

  return { tokens };
}

export default function (data) {
  // iterationInTest is unique across the whole scenario, so this walks the
  // (user, voucher) grid without ever repeating a pair: user cycles fastest,
  // and each voucher receives exactly USERS attempts in one contiguous window.
  const i = exec.scenario.iterationInTest;
  // k6 may schedule one boundary iteration at exactly duration. Do not wrap
  // back to a pair already used by this run when every request is accepted.
  if (i >= RATE * durationSeconds(DURATION)) {
    return;
  }
  const userIndex = i % USERS;
  const voucherIndex = Math.floor(i / USERS) % VOUCHER_POOL;
  const voucherId = VOUCHER_ID_BASE + voucherIndex;
  const token = data.tokens[userIndex];
  if (!token) {
    fail(`No token was prepared for user index ${userIndex}`);
  }

  const startedAt = Date.now();
  const response = http.post(
    `${BASE_URL}/user/voucher-order/seckill/${voucherId}`,
    null,
    {
      headers: { authentication: token },
      tags: { endpoint: 'seckill' },
    },
  );
  const completedAt = Date.now();

  let payload = {};
  try {
    payload = response.json() || {};
  } catch (error) {
    // Reported through admission_classified below instead of aborting peers.
  }

  const httpSuccess = response.status === 200;
  // The API serializes long IDs as strings. Only accept numeric IDs when exact.
  const hasOrderId = typeof payload.data === 'string'
    ? /^[1-9]\d*$/.test(payload.data)
    : Number.isSafeInteger(payload.data) && payload.data > 0;
  const accepted = httpSuccess && payload.code === 1 && hasOrderId;
  const outOfStock = httpSuccess && payload.code === 0 && payload.msg === 'Out of stock';
  const duplicate = httpSuccess && payload.code === 0 &&
    payload.msg === 'Duplicate voucher order is not allowed';
  const classified = accepted || outOfStock || duplicate;

  admissionRequests.add(1);
  admissionHttpSuccess.add(httpSuccess);
  admissionClassified.add(classified);
  admissionAccepted.add(accepted ? 1 : 0);
  admissionOutOfStock.add(outOfStock ? 1 : 0);
  admissionDuplicate.add(duplicate ? 1 : 0);
  admissionUnexpected.add(classified ? 0 : 1);
  allDuration.add(response.timings.duration);
  admissionBlocked.add(response.timings.blocked);
  admissionConnecting.add(response.timings.connecting);
  admissionWall.add(completedAt - startedAt);
  const phaseDuration = startedAt - exec.scenario.startTime < 5000 ? admissionFirst5s : admissionLater;
  phaseDuration.add(response.timings.duration);
  if (accepted) {
    acceptedDuration.add(response.timings.duration);
  } else {
    rejectedDuration.add(response.timings.duration);
  }
  globalIndex.add(i);
  requestStartedAt.add(startedAt);
  requestCompletedAt.add(completedAt);

  check(response, {
    'admission returned HTTP 200': () => httpSuccess,
    'admission response was classified': () => classified,
  });
}

export function handleSummary(data) {
  const counterValue = (name) => {
    const metric = data.metrics[name];
    return metric && metric.values ? metric.values.count : 0;
  };
  const trendValue = (name, stat) => {
    const metric = data.metrics[name];
    return metric && metric.values && Number.isFinite(metric.values[stat]) ? metric.values[stat] : 0;
  };

  const requests = counterValue('admission_requests');
  const accepted = counterValue('admission_accepted');
  const outOfStock = counterValue('admission_out_of_stock');
  const duplicate = counterValue('admission_duplicate');
  const unexpected = counterValue('admission_unexpected');
  const dropped = counterValue('dropped_iterations');

  const windowStart = trendValue('admission_started_at_ms', 'min');
  const windowEnd = trendValue('admission_completed_at_ms', 'max');
  const windowMs = Math.max(0, windowEnd - windowStart);
  const achievedRate = windowMs > 0 ? requests / (windowMs / 1000) : 0;

  // Index span lets the runner reconstruct which vouchers were touched even
  // when dropped iterations punch gaps in the global index sequence.
  const indexMin = trendValue('admission_global_index', 'min');
  const indexMax = trendValue('admission_global_index', 'max');

  const summaryPath = __ENV.SUMMARY_PATH || '/results/k6-capacity-summary.json';
  const line = `capacity rate=${RATE}/s achieved=${achievedRate.toFixed(1)}/s ` +
    `requests=${requests} accepted=${accepted} sold_out=${outOfStock} ` +
    `duplicate=${duplicate} unexpected=${unexpected} dropped=${dropped} ` +
    `accepted_p95=${trendValue('admission_accepted_duration', 'p(95)').toFixed(1)}ms\n`;

  return {
    stdout: line,
    [summaryPath]: JSON.stringify({
      configuration: {
        baseUrl: BASE_URL,
        targetRate: RATE,
        duration: DURATION,
        users: USERS,
        voucherIdBase: VOUCHER_ID_BASE,
        voucherPool: VOUCHER_POOL,
        preAllocatedVus: PRE_ALLOCATED_VUS,
        maxVus: MAX_VUS,
        stockPerVoucher: STOCK_PER_VOUCHER,
      },
      derived: {
        windowMs,
        startedAtMs: windowStart,
        completedAtMs: windowEnd,
        achievedRatePerSecond: achievedRate,
        droppedIterations: dropped,
        globalIndexMin: indexMin,
        globalIndexMax: indexMax,
      },
      outcomes: { requests, accepted, outOfStock, duplicate, unexpected },
      diagnostics: {
        vus: data.metrics.vus ? data.metrics.vus.values : null,
        vusMax: data.metrics.vus_max ? data.metrics.vus_max.values : null,
        iterations: counterValue('iterations'),
        blockedP95Ms: trendValue('admission_blocked_duration', 'p(95)'),
        blockedP99Ms: trendValue('admission_blocked_duration', 'p(99)'),
        connectingP95Ms: trendValue('admission_connecting_duration', 'p(95)'),
        wallP95Ms: trendValue('admission_wall_duration', 'p(95)'),
        wallP99Ms: trendValue('admission_wall_duration', 'p(99)'),
        first5sP95Ms: trendValue('admission_first5s_duration', 'p(95)'),
        laterP95Ms: trendValue('admission_later_duration', 'p(95)'),
        note: 'VU gauges are sampled by k6; request timings exclude setup/login. First5s refers to scenario start.',
      },
      latency: {
        acceptedAvgMs: trendValue('admission_accepted_duration', 'avg'),
        acceptedP95Ms: trendValue('admission_accepted_duration', 'p(95)'),
        acceptedP99Ms: trendValue('admission_accepted_duration', 'p(99)'),
        acceptedMaxMs: trendValue('admission_accepted_duration', 'max'),
        rejectedAvgMs: trendValue('admission_rejected_duration', 'avg'),
        rejectedP95Ms: trendValue('admission_rejected_duration', 'p(95)'),
        allAvgMs: trendValue('admission_duration', 'avg'),
        allP95Ms: trendValue('admission_duration', 'p(95)'),
        allP99Ms: trendValue('admission_duration', 'p(99)'),
      },
    }, null, 2),
  };
}
