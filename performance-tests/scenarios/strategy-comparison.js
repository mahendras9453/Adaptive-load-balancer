import http from 'k6/http';
import { sleep } from 'k6';
import { TARGET_URL, globalTags, intEnv, strEnv, thresholds, trendStats, verify } from '../config.js';

export const options = {
  summaryTrendStats: trendStats(),
  tags: globalTags('strategy-comparison'),
  thresholds: thresholds(),
  scenarios: {
    comparison: {
      executor: 'constant-vus',
      exec: 'hello',
      vus: intEnv('VUS', 10),
      duration: strEnv('DURATION', '2m'),
      gracefulStop: '5s',
    },
  },
};

export function hello() {
  const response = http.get(TARGET_URL);
  verify(response);
  sleep(1);
}
