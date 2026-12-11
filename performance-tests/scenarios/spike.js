import http from 'k6/http';
import { sleep } from 'k6';
import { TARGET_URL, globalTags, intEnv, requireOptIn, strEnv, thresholds, trendStats, verify } from '../config.js';

requireOptIn('K6_OPT_IN_SPIKE');

export const options = {
  summaryTrendStats: trendStats(),
  tags: globalTags('spike'),
  thresholds: thresholds({ failedRate: '0.05', p95: '2000', p99: '4000', checks: '0.95' }),
  scenarios: {
    spike: {
      executor: 'ramping-vus',
      exec: 'hello',
      startVUs: intEnv('VUS', 5),
      stages: [
        { target: intEnv('VUS', 5), duration: strEnv('BASELINE', '30s') },
        { target: intEnv('SPIKE_VUS', 40), duration: strEnv('SPIKE_RAMP', '5s') },
        { target: intEnv('SPIKE_VUS', 40), duration: strEnv('SPIKE_HOLD', '30s') },
        { target: intEnv('VUS', 5), duration: strEnv('RECOVERY', '1m') },
        { target: intEnv('MAX_VUS', 60), duration: strEnv('SPIKE_RAMP', '5s') },
        { target: intEnv('MAX_VUS', 60), duration: strEnv('SPIKE_HOLD', '30s') },
        { target: intEnv('VUS', 5), duration: strEnv('RECOVERY', '1m') },
        { target: 0, duration: strEnv('RAMP_DOWN', '10s') },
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
