// Drives enough sustained traffic through the ingress gateway to make KEDA
// scale a service up, then stops so the scale-down can be watched too.
//
// Run it with kubernetes/scripts/loadtest.ps1, which passes the variables
// below and needs nothing installed but Docker.
//
// Two things about this test are specific to how the cluster is configured,
// and both are worth understanding before changing the rate:
//
//   The gateway's public route group is limited to 50 requests/second per
//   client IP. All of this traffic comes from one machine, so it is one
//   client: ask for more than 50 and the surplus comes back as 503 from nginx
//   without ever reaching the service. The default below is 45 for that
//   reason.
//
//   Rejected requests are not counted against the service. The gateway's
//   counter records the backend it routed to, and a rate-limited request was
//   never routed anywhere, so it cannot inflate the number the autoscaler
//   reads. That is the correct behaviour -- autoscaling should respond to work
//   that arrived, not to work that was turned away.
//
// constant-arrival-rate, not constant-vus, because the autoscaler reads
// requests per second. With constant-vus the rate would fall as the service
// slows down under load, which is exactly backwards: load would ease off at
// the moment more capacity was needed.
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

// 404 is a correct answer here: the paths are deliberately ones that do not
// exist, so nothing is written and no database is touched. Without this, k6
// counts every one of them as a failed request and reports a 100% failure rate
// on a run that worked perfectly.
http.setResponseCallback(http.expectedStatuses(200, 404));

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal';
const TARGET_PATH = __ENV.TARGET_PATH || '/scenes/load-test';
const RATE = parseInt(__ENV.RATE || '45', 10);
const DURATION = __ENV.DURATION || '3m';

export const options = {
  scenarios: {
    sustained: {
      executor: 'constant-arrival-rate',
      rate: RATE,
      timeUnit: '1s',
      duration: DURATION,
      preAllocatedVUs: Math.max(20, RATE),
      maxVUs: Math.max(100, RATE * 4),
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    // Any 503 means the gateway's rate limit was hit, which makes the run
    // useless as a scaling test: the load never reached the service. Fail
    // loudly rather than produce a confusing graph.
    rate_limited: ['count<10'],
  },
};

const rateLimited = new Counter('rate_limited');

export default function () {
  const res = http.get(`${BASE_URL}${TARGET_PATH}`, {
    headers: { Host: 'localhost' },
  });

  if (res.status === 503) {
    rateLimited.add(1);
  }

  check(res, {
    'reached a service': (r) => r.status === 200 || r.status === 404,
  });
}
