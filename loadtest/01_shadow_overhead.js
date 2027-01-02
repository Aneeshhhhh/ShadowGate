import http from 'k6/http';
import { check } from 'k6';

const BASE_URL = __ENV.GATEWAY_URL || 'http://localhost:8080';
const RATE = Number(__ENV.RPS || 50);

export const options = {
  scenarios: {
    steady: {
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: '2m',
      preAllocatedVUs: 50,
      maxVUs: 150,
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
  },
};

export default function () {
  const payload = JSON.stringify({
    features: {
      req_seq: __VU * 1000000 + __ITER,
      age: 20 + (__ITER % 50),
      income: 30000 + (__ITER % 100) * 500,
      segment: __ITER % 2 === 0 ? 'retail' : 'enterprise',
      tenure_months: 1 + (__ITER % 60),
    },
  });

  const res = http.post(`${BASE_URL}/v1/predict`, payload, {
    headers: { 'Content-Type': 'application/json' },
  });

  check(res, {
    'status is 200': (r) => r.status === 200,
    'has X-Request-Id': (r) => Boolean(r.headers['X-Request-Id']),
  });
}
