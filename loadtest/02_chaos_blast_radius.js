import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.GATEWAY_URL || 'http://localhost:8080';
const MODEL_V2_URL = __ENV.MODEL_V2_URL || 'http://localhost:8002';
const RATE = Number(__ENV.RPS || 50);

export const options = {
  scenarios: {
    traffic: {
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: '3m',
      preAllocatedVUs: 50,
      maxVUs: 150,
      exec: 'predictTraffic',
    },
    chaos_injector: {
      executor: 'per-vu-iterations',
      vus: 1,
      iterations: 1,
      startTime: '60s',
      exec: 'injectChaos',
    },
  },
  thresholds: {
    http_req_failed: ['rate==0'],
  },
};

export function predictTraffic() {
  const payload = JSON.stringify({
    features: {
      req_seq: __VU * 1000000 + __ITER,
      age: 25 + (__ITER % 45),
      income: 40000 + (__ITER % 80) * 750,
      segment: __ITER % 3 === 0 ? 'vip' : 'retail',
      tenure_months: 2 + (__ITER % 48),
    },
  });

  const res = http.post(`${BASE_URL}/v1/predict`, payload, {
    headers: { 'Content-Type': 'application/json' },
  });

  check(res, {
    'status is 200 during chaos': (r) => r.status === 200,
  });
}

export function injectChaos() {
  http.post(
    `${MODEL_V2_URL}/admin/chaos`,
    JSON.stringify({ artificial_delay_ms: 2000, error_rate: 0.8 }),
    { headers: { 'Content-Type': 'application/json' } }
  );
  sleep(90);
  http.post(`${MODEL_V2_URL}/admin/chaos/reset`, null, {});
}
