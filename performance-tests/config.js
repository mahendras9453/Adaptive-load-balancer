import { check } from 'k6';
import { Counter } from 'k6/metrics';

export function strEnv(name, fallback) {
  const value = __ENV[name];
  return value === undefined || value === '' ? fallback : value;
}

export function intEnv(name, fallback) {
  const value = strEnv(name, '');
  if (value === '') {
    return fallback;
  }
  const parsed = Number(value);
  return Number.isFinite(parsed) ? Math.trunc(parsed) : fallback;
}

export const BASE_URL = strEnv('BASE_URL', 'http://localhost:8080').replace(/\/+$/, '');
export const TARGET_PATH = '/' + strEnv('TARGET_PATH', '/api/hello').replace(/^\/+/, '');
export const TARGET_URL = BASE_URL + TARGET_PATH;
export const STRATEGY = strEnv('STRATEGY', 'unspecified');
export const RUN_ID = strEnv('RUN_ID', 'manual');
export const EXPECT_HELLO = TARGET_PATH === '/api/hello';

export const backendRequests = new Counter('backend_requests');

export function requireOptIn(name) {
  const value = strEnv(name, '').toLowerCase();
  if (value !== '1' && value !== 'true' && value !== 'yes') {
    throw new Error(`${name} must be set to 1 to run this resource-intensive test`);
  }
}

export function globalTags(scenario) {
  return {
    scenario: scenario,
    strategy: STRATEGY,
    run_id: RUN_ID,
  };
}

export function trendStats() {
  return ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'];
}

export function thresholds(defaults = {}) {
  const failedRate = strEnv('MAX_HTTP_FAILED_RATE', defaults.failedRate ?? '0.01');
  const p95 = strEnv('MAX_P95_MS', defaults.p95 ?? '1000');
  const p99 = strEnv('MAX_P99_MS', defaults.p99 ?? '2000');
  const checks = strEnv('MIN_CHECK_RATE', defaults.checks ?? '0.99');
  return {
    http_req_failed: [`rate<${failedRate}`],
    http_req_duration: [`p(95)<${p95}`, `p(99)<${p99}`],
    checks: [`rate>=${checks}`],
  };
}

export function verify(response) {
  const checks = {
    'status is 200': (r) => r.status === 200,
  };

  if (EXPECT_HELLO) {
    checks['hello body has instanceId'] = (r) => {
      try {
        return typeof JSON.parse(r.body).instanceId === 'string';
      } catch (e) {
        return false;
      }
    };
  }

  const passed = check(response, checks);

  if (EXPECT_HELLO && response.status === 200) {
    try {
      const body = JSON.parse(response.body);
      if (body.instanceId) {
        backendRequests.add(1, { instance: String(body.instanceId), strategy: STRATEGY });
      }
    } catch (e) {
      return passed;
    }
  }

  return passed;
}
