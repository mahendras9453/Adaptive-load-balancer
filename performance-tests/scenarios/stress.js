import http from 'k6/http';
import { sleep } from 'k6';
import { TARGET_URL, globalTags, intEnv, requireOptIn, strEnv, thresholds, trendStats, verify } from '../config.js';

requireOptIn('K6_OPT_IN_STRESS');

export const options = {
  summaryTrendStats: trendStats(),
  tags: globalTags('stress'),
  thresholds: thresholds({ failedRate: '0.10', p95: '3000', p99: '5000', checks: '0.90' }),
  scenarios: {
    stress: {
      executor: 'ramping-vus',
      exec: 'hello',
      startVUs: intEnv('VUS', 10),
      stages: [
        { target: intEnv('PEAK_VUS', 30), duration: strEnv('RAMP_UP', '30s') },
        { target: intEnv('MAX_VUS', 60), duration: strEnv('RAMP_UP', '30s') },
        { target: intEnv('MAX_VUS', 60), duration: strEnv('HOLD', '2m') },
        { target: 0, duration: strEnv('RAMP_DOWN', '15s') },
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
