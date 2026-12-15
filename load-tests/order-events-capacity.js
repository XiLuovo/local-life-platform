import http from 'k6/http';
import exec from 'k6/execution';
import { check, fail } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE_URL = (__ENV.BASE_URL || 'http://app:8080').replace(/\/$/, '');
const RATE = Number(__ENV.RATE || 20);
const SECONDS = Number(__ENV.SECONDS || 30);
const PREFIX = __ENV.ORDER_PREFIX;
const success = new Counter('payment_success');
const errors = new Counter('payment_errors');
const latency = new Trend('payment_duration', true);

export const options = {
  scenarios: { payments: {
    executor: 'constant-arrival-rate', rate: RATE, timeUnit: '1s',
    duration: `${SECONDS}s`, preAllocatedVUs: 30, maxVUs: 100,
  } },
  thresholds: { payment_errors: ['count==0'], dropped_iterations: ['count==0'] },
  summaryTrendStats: ['avg', 'min', 'max', 'p(95)', 'p(99)'],
};

export function setup() {
  const phone = '13908000001';
  http.post(`${BASE_URL}/user/user/code?phone=${phone}`, null);
  const login = http.post(`${BASE_URL}/user/user/login`,
    JSON.stringify({phone, code: '123456'}),
    {headers: {'Content-Type': 'application/json'}});
  const body = login.json();
  if (login.status !== 200 || !body || body.code !== 1 || !body.data || !body.data.token) { fail('Payment load-test login failed'); }
  return {token: body.data.token};
}

export default function (data) {
  const index = exec.scenario.iterationInTest;
  if (index >= RATE * SECONDS) { return; }
  const response = http.put(`${BASE_URL}/user/order/payment`,
    JSON.stringify({orderNumber: `${PREFIX}${index}`, payMethod: 1}),
    {headers: {'Content-Type': 'application/json', authentication: data.token}});
  let payload = {};
  try { payload = response.json() || {}; } catch (_) { /* Count below. */ }
  const passed = response.status === 200 && payload.code === 1;
  success.add(passed ? 1 : 0);
  errors.add(passed ? 0 : 1);
  latency.add(response.timings.duration);
  check(response, {'payment accepted': () => passed});
}

export function handleSummary(data) {
  const count = name => data.metrics[name]?.values?.count || 0;
  const values = data.metrics.payment_duration?.values || {};
  const result = {rate: RATE, seconds: SECONDS, prefix: PREFIX,
    expected: RATE * SECONDS, success: count('payment_success'),
    errors: count('payment_errors'), dropped: count('dropped_iterations'), latency: values};
  return {[__ENV.SUMMARY_PATH]: JSON.stringify(result, null, 2),
    stdout: `payments rate=${RATE}/s success=${result.success} errors=${result.errors} ` +
      `dropped=${result.dropped} p95=${(values['p(95)'] || 0).toFixed(1)}ms\n`};
}
