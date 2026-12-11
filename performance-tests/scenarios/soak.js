import http from 'k6/http';
import { sleep } from 'k6';
import { TARGET_URL, globalTags, intEnv, requireOptIn, strEnv, thresholds, trendStats, verify } from '../config.js';

requireOptIn('K6_OPT_IN_SOAK');

export const options = {
  summaryTrendStats: trendStats(),
  tags: globalTags('soak'),
  thresholds: thresholds(),
  scenarios: {
    soak: {
      executor: 'constant-vus',
      exec: 'hello',
      vus: intEnv('VUS', 10),
      duration: strEnv('DURATION', '30m'),
      gracefulStop: '10s',
    },
  },
};

export function hello() {
  const response = http.get(TARGET_URL);
  verify(response);
  sleep(1);
}
