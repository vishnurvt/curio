// Many shoppers at once: mostly asking for picks, sometimes viewing or liking, sometimes searching.
// Requests arrive at a fixed rate whether or not earlier ones have finished, as they would for real.
import { check } from "k6";
import http from "k6/http";
import { Counter } from "k6/metrics";
import { uuidv4 } from "./uuid.js";

const ENGINE = __ENV.ENGINE || "http://localhost:8080";
const RATE = Number(__ENV.RATE || 200);
const VISITORS = Number(__ENV.VISITORS || 2000);
const levels = new Counter("answers");
const WORDS = ["camera", "vintage pyrex", "lego star wars", "pokemon card", "barbie", "typewr"];

export const options = {
  scenarios: {
    shoppers: {
      executor: "constant-arrival-rate",
      rate: RATE,
      timeUnit: "1s",
      duration: __ENV.DURATION || "60s",
      preAllocatedVUs: 50,
      maxVUs: 400,
    },
  },
  thresholds: {
    "http_req_duration{name:recommendations}": [`p(99)<${__ENV.LIMIT_MS || 50}`],
    http_req_failed: ["rate==0"],
    "http_req_failed{name:recommendations}": ["rate==0"],
    "http_req_failed{name:events}": ["rate>=0"],
    checks: ["rate==1"],
    dropped_iterations: ["count==0"],
    // Listed so that the summary shows them separately.
    "http_req_duration{name:events}": ["p(99)>=0"],
    "http_req_duration{name:search}": ["p(99)>=0"],
    "answers{level:ranked}": ["count>=0"],
    "answers{level:matched}": ["count>=0"],
    "answers{level:related}": ["count>=0"],
    "answers{level:popular}": ["count>=0"],
  },
  summaryTrendStats: ["med", "p(95)", "p(99)", "max"],
};

/** Visitors arrive with a few views each, so most requests use the models. */
export function setup() {
  const items = [];
  let cursor = "";
  for (let page = 0; page < 20; page++) {
    const body = http.get(`${ENGINE}/v1/items?limit=60${cursor && `&cursor=${cursor}`}`).json();
    body.items.forEach((item) => items.push(item.id));
    if (!body.nextCursor) break;
    cursor = body.nextCursor;
  }
  const visitors = Array.from({ length: VISITORS }, () => uuidv4());
  const requests = [];
  for (const visitor of visitors) {
    for (let i = 0; i < 1 + Math.floor(Math.random() * 6); i++) {
      requests.push(event(visitor, any(items), "view"));
    }
  }
  for (let i = 0; i < requests.length; i += 20) http.batch(requests.slice(i, i + 20));
  return { items, visitors };
}

export default function ({ items, visitors }) {
  const visitor = any(visitors);
  const dice = Math.random();
  if (dice < 0.8) {
    const answer = http.get(`${ENGINE}/v1/recommendations?limit=9&explain=true`, {
      headers: { "X-Visitor-Id": visitor },
      tags: { name: "recommendations" },
    });
    const good = check(answer, {
      "got a full list": (r) => r.status === 200 && r.json("items").length === 9,
    });
    if (good) levels.add(1, { level: answer.json("level") });
  } else if (dice < 0.95) {
    const [method, url, body, params] = event(visitor, any(items), dice < 0.92 ? "view" : "like");
    const saved = http.request(method, url, body, params);
    check(saved, { "event saved": (r) => r.status === 201 });
  } else {
    const query = encodeURIComponent(any(WORDS));
    const found = http.get(`${ENGINE}/v1/search?q=${query}`, { tags: { name: "search" } });
    check(found, { "got an answer": (r) => r.status === 200 });
  }
}

function event(visitor, itemId, action) {
  return [
    "POST",
    `${ENGINE}/v1/events`,
    JSON.stringify({ eventId: uuidv4(), itemId, action }),
    {
      headers: { "Content-Type": "application/json", "X-Visitor-Id": visitor },
      tags: { name: "events" },
    },
  ];
}

function any(list) {
  return list[Math.floor(Math.random() * list.length)];
}

export function handleSummary(data) {
  const time = (name) => data.metrics[`http_req_duration{name:${name}}`].values;
  const count = (name) => (data.metrics[name] ? data.metrics[name].values.count || 0 : 0);
  const failed = (name) => data.metrics[name].values.passes;
  const summary = {
    rate: RATE,
    duration: __ENV.DURATION || "60s",
    recommendations: time("recommendations"),
    events: time("events"),
    searches: time("search"),
    requests: data.metrics.http_reqs.values.count,
    failed: failed("http_req_failed"),
    failedRecommendations: failed("http_req_failed{name:recommendations}"),
    failedEvents: failed("http_req_failed{name:events}"),
    neverSent: count("dropped_iterations"),
    answers: Object.fromEntries(
      ["ranked", "matched", "related", "popular"].map((l) => [l, count(`answers{level:${l}}`)]),
    ),
  };
  if (__ENV.FORMAT === "json") return { stdout: `\n${JSON.stringify(summary)}\n` };
  const line = (v) => ["med", "p(95)", "p(99)", "max"].map((k) => v[k].toFixed(1)).join(" / ");
  const lines = [
    `${summary.rate} requests a second for ${summary.duration}`,
    `milliseconds            median / 95% / 99% / slowest`,
    `  recommendations       ${line(summary.recommendations)}`,
    `  events                ${line(summary.events)}`,
    `  searches              ${line(summary.searches)}`,
    `failed requests         ${summary.failed}`,
    `requests never sent     ${summary.neverSent}`,
    `answered by             ` +
      Object.entries(summary.answers)
        .map(([level, n]) => `${level} ${n}`)
        .join(", "),
  ];
  return { stdout: `\n${lines.join("\n")}\n\n` };
}
