import http from 'k6/http';
import { check } from 'k6';

const BASE_URL = __ENV.GATEWAY_URL || 'http://localhost:8080';
const RATE = Number(__ENV.RPS || 50);

export const options = {
  scenarios: {
    cache_test: {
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

// Skewed pool so ~30%+ of requests repeat for Redis cache acceleration
export default function () {
  const bucket = Math.random() < 0.35 ? Math.floor(Math.random() * 20) : Math.floor(Math.random() * 1000);
  const payload = JSON.stringify({
    features: {
      age: 20 + (bucket % 50),
      income: 30000 + (bucket % 200) * 250,
      segment: bucket % 2 === 0 ? 'retail' : 'smb',
      tenure_months: 1 + (bucket % 36),
    },
  });

  const res = http.post(`${BASE_URL}/v1/predict`, payload, {
    headers: { 'Content-Type': 'application/json' },
  });

  check(res, {
    'status is 200': (r) => r.status === 200,
  });
}
