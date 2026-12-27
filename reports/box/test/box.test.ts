import { createScheduledController, env } from "cloudflare:test";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import worker, { type Env } from "../src/index.ts";
import { networkOf } from "../src/auth.ts";
import {
  DAILY_REPORT_CAP,
  LEASE_SECONDS,
  MAX_SEALED_ANSWER_BYTES,
  MAX_SEALED_REPORT_BYTES,
  REPORTS_PER_FETCH,
  REPORT_SECONDS,
  SEALED_SECONDS,
  TAKEN_BACK_SECONDS,
  deriveKeyHash,
  randomHex128,
} from "../../shared/protocol.ts";

const SECRET = "test-desk-secret-00000000000000000000";
const START = Date.parse("2026-12-27T12:00:00Z");

interface Call {
  method?: string;
  body?: BodyInit;
  headers?: Record<string, string>;
  from?: string;
  env?: Partial<Env>;
}

let lastAddress = 0;

async function call(path: string, options: Call = {}): Promise<Response> {
  const headers = new Headers(options.headers);
  headers.set("CF-Connecting-IP", options.from ?? `198.51.${100 + (++lastAddress >> 8)}.${lastAddress & 255}`);
  const request = new Request(`https://box.example${path}`, {
    method: options.method ?? "GET",
    headers,
    ...(options.body === undefined ? {} : { body: options.body }),
  });
  return worker.fetch(request as Parameters<typeof worker.fetch>[0], { ...env, ...options.env });
}

function sealed(bytes: number, letter = "A"): string {
  return letter.repeat(Math.ceil((bytes * 4) / 3));
}

interface Phone {
  id: string;
  key: string;
  body: Record<string, unknown>;
}

async function phone(change: Record<string, unknown> = {}): Promise<Phone> {
  const id = randomHex128();
  const key = randomHex128();
  const key_hash = await deriveKeyHash(id, key);
  return { id, key, body: { id, key_id: 1, key_hash, sealed_report: sealed(128), ...change } };
}

const asJson = { "Content-Type": "application/json" };

function leave(p: Phone, options: Call = {}): Promise<Response> {
  return call("/v1/reports", {
    method: "POST",
    headers: asJson,
    body: JSON.stringify(p.body),
    ...options,
  });
}

function own(method: string, id: string, key: string): Promise<Response> {
  return call(`/v1/reports/${id}`, { method, headers: { Authorization: `Bearer ${key}` } });
}
const ask = (p: Phone) => own("GET", p.id, p.key);
const takeBack = (p: Phone) => own("DELETE", p.id, p.key);

function desk(action: string, body?: unknown, options: Call = {}): Promise<Response> {
  return call(`/v1/desk/${action}`, {
    method: "POST",
    headers: { ...asJson, Authorization: `Bearer ${SECRET}` },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    ...options,
  });
}

interface Fetched {
  reports: { id: string; lease_id: string; sealed_report: string }[];
  taken_back: string[];
}
const fetchAsDesk = async () => (await (await desk("fetch")).json()) as Fetched;

async function confirm(reports: Fetched["reports"]): Promise<number> {
  const body = { reports: reports.map(({ id, lease_id }) => ({ id, lease_id })) };
  return ((await (await desk("confirm", body)).json()) as { confirmed: number }).confirmed;
}

async function countOfToday(): Promise<number> {
  const row = await env.DB.prepare("SELECT count FROM daily_counts WHERE day = '2026-12-27'").first<{
    count: number;
  }>();
  return row?.count ?? 0;
}

async function setCount(count: number): Promise<void> {
  await env.DB.prepare("INSERT OR REPLACE INTO daily_counts VALUES ('2026-12-27', ?)")
    .bind(count)
    .run();
}

const later = (seconds: number) => vi.setSystemTime(START + seconds * 1000);

beforeEach(async () => {
  vi.useFakeTimers({ toFake: ["Date"] });
  later(0);
  await env.DB.batch(
    ["reports", "daily_counts", "taken_back"].map((t) => env.DB.prepare(`DELETE FROM ${t}`)),
  );
});
afterEach(() => vi.useRealTimers());

describe("the way of a report", () => {
  it("goes from the phone to our side, and the answer back", async () => {
    const p = await phone();
    const left = await leave(p);
    expect(left.status).toBe(201);
    expect(left.headers.get("Cache-Control")).toBe("no-store");
    const expires_at = START / 1000 + REPORT_SECONDS;
    expect(await left.json()).toEqual({ state: "waiting", expires_at });

    const { reports } = await fetchAsDesk();
    expect(reports).toMatchObject([{ id: p.id, key_id: 1, sealed_report: p.body.sealed_report }]);
    expect(await confirm(reports)).toBe(1);
    const row = await env.DB.prepare("SELECT sealed_report FROM reports").first();
    expect(row).toEqual({ sealed_report: null });
    expect(await (await ask(p)).json()).toEqual({
      state: "received",
      expires_at,
      sealed_answer: null,
      answered_at: null,
    });

    const sealed_answer = sealed(96, "B");
    expect((await desk("answer", { id: p.id, state: "fixed", sealed_answer })).status).toBe(200);
    expect(await (await ask(p)).json()).toEqual({
      state: "fixed",
      expires_at,
      sealed_answer,
      answered_at: START / 1000,
    });
  });

  it("holds nothing but what the contract names", async () => {
    await leave(await phone(), { from: "203.0.113.42" });
    const row = await env.DB.prepare("SELECT * FROM reports").first();
    expect(Object.keys(row!).sort()).toEqual(
      [
        "answered_at", "created_at", "expires_at", "id", "key_hash", "key_id", "lease_id",
        "lease_until", "sealed_answer", "sealed_report", "state",
      ],
    );
    expect(JSON.stringify(row)).not.toContain("203.0.113");
  });

  it("writes nothing to the log, also when the store is down", async () => {
    const spies = (["log", "info", "warn", "error", "debug"] as const).map((m) => vi.spyOn(console, m));
    const down = new Proxy({} as D1Database, {
      get() {
        throw new Error("a fault with the words of the store");
      },
    });
    const answer = await leave(await phone(), { env: { DB: down } });
    expect(answer.status).toBe(503);
    expect(await answer.text()).toBe('{"error":"unavailable"}');
    for (const spy of spies) expect(spy).not.toHaveBeenCalled();
  });
});

describe("sent again", () => {
  it("is one report, before and after our side has it, and when the day is full", async () => {
    const p = await phone();
    expect((await leave(p)).status).toBe(201);
    expect((await leave(p)).status).toBe(200);
    await confirm((await fetchAsDesk()).reports);
    await setCount(DAILY_REPORT_CAP);
    const again = await leave(p);
    expect(again.status).toBe(200);
    expect(await again.json()).toMatchObject({ state: "received" });
    expect((await fetchAsDesk()).reports).toEqual([]);
  });

  it("is one report when both come at once", async () => {
    const p = await phone();
    const both = await Promise.all([leave(p), leave(p)]);
    expect(both.map((r) => r.status).sort()).toEqual([200, 201]);
    expect(await countOfToday()).toBe(1);
  });

  it("cannot be written over with another key", async () => {
    const p = await phone();
    await leave(p);
    const stranger = await phone({ id: p.id, sealed_report: sealed(200, "C") });
    expect((await leave(stranger)).status).toBe(409);
    expect((await leave({ ...p, body: { ...p.body, key_id: 2 } })).status).toBe(409);
    expect((await fetchAsDesk()).reports[0]!.sealed_report).toBe(p.body.sealed_report);
  });

  it("does not come back once it was taken back", async () => {
    const p = await phone();
    await leave(p);
    await takeBack(p);
    const late = await leave(p);
    expect(late.status).toBe(410);
    expect(await late.json()).toEqual({ error: "taken_back" });
    expect((await fetchAsDesk()).reports).toEqual([]);
  });
});

describe("somebody else's report", () => {
  it("gives the same answer for a wrong key, no key and no such report", async () => {
    const p = await phone();
    await leave(p);
    const wrong = [
      ["GET", p.id, randomHex128()],
      ["DELETE", p.id, randomHex128()],
      ["GET", randomHex128(), p.key],
      ["DELETE", randomHex128(), p.key],
      ["GET", p.id, ""],
      ["GET", p.id, p.key.toUpperCase()],
      ["GET", p.id, `${p.key}, Bearer ${p.key}`],
      ["GET", p.id.toUpperCase().replace(/^\d/, "F"), p.key],
      ["GET", `${p.id}%00`, p.key],
      ["GET", "%27%20OR%201%3D1--", p.key],
    ] as const;
    for (const [method, id, key] of wrong) {
      const answer = await own(method, id, key);
      expect([answer.status, await answer.text()]).toEqual([404, '{"error":"not_found"}']);
    }
    expect((await ask(p)).status).toBe(200);
  });

  it("does not list anything and knows no other paths or methods", async () => {
    await leave(await phone());
    for (const path of ["/", "/v1/reports", "/v1/reports/", "/v1//reports", "/v1/desk/fetch", "/v1/desk"]) {
      expect((await call(path)).status).toBe(404);
    }
    for (const method of ["PUT", "PATCH", "OPTIONS", "HEAD", "POST"]) {
      expect((await call(`/v1/reports/${randomHex128()}`, { method })).status).toBe(404);
    }
  });
});

describe("the secret of our side", () => {
  it.each([undefined, "", "short", "x".repeat(31)])("stays shut with %j in the settings", async (secret) => {
    const answer = await desk("fetch", undefined, {
      headers: { Authorization: `Bearer ${secret ?? "undefined"}` },
      env: { DESK_SECRET: secret } as Partial<Env>,
    });
    expect(answer.status).toBe(503);
  });

  it.each([
    "",
    "Bearer ",
    "Bearer wrong",
    `Basic ${SECRET}`,
    `Bearer ${SECRET}x`,
    `Bearer ${SECRET.slice(1)}`,
    `Bearer ${SECRET}, Bearer ${SECRET}`,
  ])("refuses %j", async (Authorization) => {
    for (const action of ["fetch", "confirm", "answer"]) {
      expect((await desk(action, {}, { headers: { ...asJson, Authorization } })).status).toBe(401);
    }
  });
});

describe("form and size", () => {
  it("refuses unknown fields and wrong forms", async () => {
    for (const change of [
      { extra: 1 },
      { id: "x" },
      { id: ["0".repeat(32)] },
      { id: `${"0".repeat(32)}\n` },
      { key_id: 0 },
      { key_id: 1.5 },
      { key_id: "1" },
      { key_hash: "bad" },
      { sealed_report: sealed(47) },
      { sealed_report: `${sealed(64)}==` },
      { sealed_report: null },
    ]) {
      expect((await leave(await phone(change))).status, JSON.stringify(change)).toBe(400);
    }
    const p = await phone();
    for (const body of ["", "[]", "null", JSON.stringify(p.body).slice(0, -5), "\xff"]) {
      expect((await leave(p, { body })).status, body).toBe(400);
    }
    expect((await leave(p, { headers: { "Content-Type": "text/plain" } })).status).toBe(415);
    for (const state of ["waiting", "received", "duplicate", ""]) {
      const answer = await desk("answer", { id: p.id, state, sealed_answer: sealed(64) });
      expect(answer.status, state).toBe(400);
    }
  });

  it("takes the largest that is agreed and nothing above", async () => {
    expect((await leave(await phone({ sealed_report: sealed(MAX_SEALED_REPORT_BYTES) }))).status).toBe(201);
    expect((await leave(await phone({ sealed_report: sealed(MAX_SEALED_REPORT_BYTES + 3) }))).status).toBe(413);
    const { id } = await phone();
    const sealed_answer = sealed(MAX_SEALED_ANSWER_BYTES + 3);
    expect((await desk("answer", { id, state: "read", sealed_answer })).status).toBe(413);
  });

  it("stops a body without a length as soon as it is too large", async () => {
    let sent = 0;
    const body = new ReadableStream<Uint8Array>({
      pull(controller) {
        sent += 65_536;
        controller.enqueue(new Uint8Array(65_536).fill(65));
      },
    });
    expect((await leave(await phone(), { body })).status).toBe(413);
    expect(sent).toBeLessThan(400_000);
  });

  it("does not read a body whose stated length is too large", async () => {
    let sent = 0;
    const body = new ReadableStream<Uint8Array>(
      { pull: (controller) => controller.enqueue(new Uint8Array(++sent)) },
      { highWaterMark: 0 },
    );
    const headers = { ...asJson, "Content-Length": "10000000" };
    expect((await leave(await phone(), { body, headers })).status).toBe(413);
    expect(sent).toBe(0);
  });

  it("does not unpack a compressed body", async () => {
    const p = await phone();
    const packed = new Blob([JSON.stringify(p.body)]).stream().pipeThrough(new CompressionStream("gzip"));
    const headers = { ...asJson, "Content-Encoding": "gzip" };
    expect((await leave(p, { body: packed, headers })).status).toBe(400);
  });
});

describe("limits", () => {
  it("lets five a minute through from one network", async () => {
    const statuses = [];
    for (let i = 1; i <= 6; i++) {
      statuses.push((await leave(await phone(), { from: `2001:db8:1:2::${i}` })).status);
    }
    expect(statuses).toEqual([201, 201, 201, 201, 201, 429]);
    expect((await leave(await phone(), { from: "2001:db8:1:3::1" })).status).toBe(201);
  });

  it("gives Cloudflare the same name for one network, whatever machine asks", async () => {
    const keys: string[] = [];
    const LEAVE_LIMITER: RateLimit = {
      limit: async ({ key }) => {
        keys.push(key);
        return { success: true };
      },
    };
    await leave(await phone(), { from: "203.0.113.42", env: { LEAVE_LIMITER } });
    expect(keys).toEqual(["203.0.113.42"]);
  });

  it("knows a network by the first half of an IPv6 address", () => {
    expect(networkOf("2001:db8::1")).toBe("2001:db8:0:0");
    expect(networkOf("2001:0DB8:0000:0000:9:9:9:9")).toBe("2001:db8:0:0");
    expect(networkOf("::1")).toBe("0:0:0:0");
    expect(networkOf(null)).toBe("unknown");
  });

  it("gives the last place of the day to one of two", async () => {
    await setCount(DAILY_REPORT_CAP - 1);
    const both = await Promise.all([leave(await phone()), leave(await phone())]);
    expect(both.map((r) => r.status).sort()).toEqual([201, 503]);
    expect(await countOfToday()).toBe(DAILY_REPORT_CAP);
    const full = both.find((r) => r.status === 503)!;
    expect(full.headers.get("Retry-After")).toBe("43200");
    expect(await full.json()).toEqual({ error: "box_full", retry_after: 43_200 });
    later(43_200);
    expect((await leave(await phone())).status).toBe(201);
  });

  it("does not give a place back for a report taken back", async () => {
    const p = await phone();
    await leave(p);
    await takeBack(p);
    expect(await countOfToday()).toBe(1);
  });
});

describe("fetching", () => {
  it("hands each report to one of two desks", async () => {
    for (let i = 0; i < REPORTS_PER_FETCH + 2; i++) await leave(await phone());
    const [a, b] = await Promise.all([fetchAsDesk(), fetchAsDesk()]);
    const ids = [...a.reports, ...b.reports].map((r) => r.id);
    expect(ids).toHaveLength(REPORTS_PER_FETCH + 2);
    expect(new Set(ids).size).toBe(ids.length);
  });

  it("offers a report again after a crash, and only the new lease counts", async () => {
    await leave(await phone());
    const first = await fetchAsDesk();
    later(LEASE_SECONDS - 1);
    expect((await fetchAsDesk()).reports).toEqual([]);
    later(LEASE_SECONDS);
    const second = await fetchAsDesk();
    expect(second.reports).toHaveLength(1);
    expect(await confirm(first.reports)).toBe(0);
    expect(await confirm(second.reports)).toBe(1);
    expect(await confirm(second.reports)).toBe(0);
  });

  it("says again and again what was taken back, before, during and after the fetch", async () => {
    const before = await phone();
    const during = await phone();
    const after = await phone();
    await leave(before);
    await takeBack(before);
    await leave(during);
    const first = await fetchAsDesk();
    await takeBack(during);
    expect(await confirm(first.reports)).toBe(0);
    await leave(after);
    await confirm((await fetchAsDesk()).reports);
    await takeBack(after);
    const all = [before.id, during.id, after.id].sort();
    for (let run = 0; run < 2; run++) expect((await fetchAsDesk()).taken_back.sort()).toEqual(all);
    const answer = { id: after.id, state: "read", sealed_answer: sealed(64) };
    expect((await desk("answer", answer)).status).toBe(404);
  });

  it("hands over reports and a month of numbers taken back, all at their largest", async () => {
    for (let i = 0; i < REPORTS_PER_FETCH; i++) {
      await leave(await phone({ sealed_report: sealed(MAX_SEALED_REPORT_BYTES) }));
    }
    await env.DB.prepare(
      `WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < ?)
       INSERT INTO taken_back SELECT printf('%032x', i), ? FROM n`,
    ).bind(DAILY_REPORT_CAP * 30, START / 1000 + 1).run();
    const { reports, taken_back } = await fetchAsDesk();
    expect(reports).toHaveLength(REPORTS_PER_FETCH);
    expect(new Set(taken_back).size).toBe(DAILY_REPORT_CAP * 30);
  });
});

describe("times", () => {
  const cleanUp = (seconds: number) => {
    const scheduledTime = START + seconds * 1000;
    return worker.scheduled(createScheduledController({ scheduledTime, cron: "" }), env);
  };
  const stateOf = async (p: Phone) => ((await (await ask(p)).json()) as { state: string }).state;
  const answerTo = (p: Phone) =>
    desk("answer", { id: p.id, state: "fixed", sealed_answer: sealed(64) });

  it("says that a report did not reach us, from the second on in which it may go", async () => {
    const p = await phone();
    await leave(p);
    later(SEALED_SECONDS - 1);
    await cleanUp(SEALED_SECONDS - 1);
    expect(await stateOf(p)).toBe("waiting");
    later(SEALED_SECONDS);
    expect(await stateOf(p)).toBe("lost");
    expect((await fetchAsDesk()).reports).toEqual([]);

    await cleanUp(SEALED_SECONDS);
    expect(await env.DB.prepare("SELECT sealed_report FROM reports").first()).toEqual({
      sealed_report: null,
    });
    expect(await stateOf(p)).toBe("lost");
    const again = await leave(p);
    expect([again.status, await again.json()]).toMatchObject([200, { state: "lost" }]);
    expect((await takeBack(p)).status).toBe(200);
  });

  it("does not call a report lost that we have", async () => {
    const [confirmed, answered, slow] = [await phone(), await phone(), await phone()];
    await leave(confirmed);
    await leave(answered);
    await confirm((await fetchAsDesk()).reports.filter(({ id }) => id === confirmed.id));
    await answerTo(answered);
    await leave(slow);
    later(SEALED_SECONDS - 1);
    const { reports } = await fetchAsDesk();
    later(SEALED_SECONDS);
    await cleanUp(SEALED_SECONDS);
    // The confirmation of a report that was fetched in the last second.
    expect(await confirm(reports.filter(({ id }) => id === slow.id))).toBe(1);
    expect(await Promise.all([confirmed, answered, slow].map(stateOf))).toEqual([
      "received", "fixed", "received",
    ]);
  });

  it("answers and takes back for 180 days, and then deletes the rest", async () => {
    const [p, other] = [await phone(), await phone()];
    await leave(p);
    await leave(other);
    await confirm((await fetchAsDesk()).reports);
    later(REPORT_SECONDS - 1);
    await cleanUp(REPORT_SECONDS - 1);
    expect((await answerTo(p)).status).toBe(200);
    expect(await stateOf(p)).toBe("fixed");
    expect((await takeBack(other)).status).toBe(200);

    later(REPORT_SECONDS);
    expect((await ask(p)).status).toBe(404);
    expect((await takeBack(p)).status).toBe(404);
    expect((await answerTo(p)).status).toBe(404);
    // Taken back in the last second: our side still hears it for 30 days.
    expect((await fetchAsDesk()).taken_back).toEqual([other.id]);
    await cleanUp(REPORT_SECONDS);
    expect(await env.DB.prepare("SELECT id FROM reports").first()).toBeNull();
    expect(await env.DB.prepare("SELECT day FROM daily_counts").first()).toBeNull();

    later(REPORT_SECONDS - 1 + TAKEN_BACK_SECONDS);
    expect(await fetchAsDesk()).toEqual({ reports: [], taken_back: [] });
    await cleanUp(REPORT_SECONDS - 1 + TAKEN_BACK_SECONDS);
    expect(await env.DB.prepare("SELECT id FROM taken_back").first()).toBeNull();
  });
});
