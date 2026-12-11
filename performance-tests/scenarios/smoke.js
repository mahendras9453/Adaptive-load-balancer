import http from 'k6/http';
import { sleep } from 'k6';
import { TARGET_URL, globalTags, intEnv, strEnv, thresholds, trendStats, verify } from '../config.js';

export const options = {
  summaryTrendStats: trendStats(),
  tags: globalTags('smoke'),
  thresholds: thresholds(),
  scenarios: {
    smoke: {
      executor: 'constant-vus',
      exec: 'hello',
      vus: intEnv('VUS', 2),
      duration: strEnv('DURATION', '30s'),
      gracefulStop: '5s',
    },
  },
};

export function hello() {
  const response = http.get(TARGET_URL);
  verify(response);
  sleep(1);
}
