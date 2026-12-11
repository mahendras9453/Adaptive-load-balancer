import http from 'k6/http';
import { sleep } from 'k6';
import { TARGET_URL, globalTags, intEnv, strEnv, thresholds, trendStats, verify } from '../config.js';

export const options = {
  summaryTrendStats: trendStats(),
  tags: globalTags('load'),
  thresholds: thresholds(),
  scenarios: {
    load: {
      executor: 'ramping-vus',
      exec: 'hello',
      startVUs: intEnv('VUS', 5),
      stages: [
        { target: intEnv('PEAK_VUS', 20), duration: strEnv('RAMP_UP', '1m') },
        { target: intEnv('PEAK_VUS', 20), duration: strEnv('HOLD', '2m') },
        { target: 0, duration: strEnv('RAMP_DOWN', '30s') },
      ],
      gracefulRampDown: '10s',
    },
  },
};

export function hello() {
  const response = http.get(TARGET_URL);
  verify(response);
  sleep(1);
}
