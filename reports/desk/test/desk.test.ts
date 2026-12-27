import { spawnSync } from "node:child_process";
import {
  chmodSync,
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  readdirSync,
  rmSync,
  statSync,
  utimesSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { createTestHarness } from "wrangler";
import { deriveKeyHash, randomHex128 } from "../../shared/protocol.ts";
import { answer, fetchAll, openKept, show, type Box } from "../src/commands.ts";
import { fromBase64Url, generateKeyPair, openSealed, seal, toBase64Url } from "../src/seal.ts";
import { deleteReports, makeKeyPair, readReport, tidy } from "../src/store.ts";

const WORDS = "Müller, Café, Straße, 東京 🚂";
const SECRET = "test-desk-secret-00000000000000000000";
const BOX_DIR = join(import.meta.dirname, "../../box");

interface Db {
  exec(sql: string): Promise<unknown>;
  prepare(sql: string): { bind(value: string): { all(): Promise<{ results: unknown[] }> } };
}

/** The box as it runs at Cloudflare, on this computer only. */
const server = createTestHarness({
  root: BOX_DIR,
  workers: [{ configPath: "./wrangler.jsonc", vars: { DESK_SECRET: SECRET } }],
});
let box: Box;
let db: Db;
let dir: string;
let keys: string;
let reports: string;
let deskKey: Uint8Array;

beforeAll(async () => {
  box = { url: (await server.listen()).url.href, secret: SECRET };
  const env = await server.getWorker().getEnv();
  db = env.DB as Db;
  const sql = readFileSync(join(BOX_DIR, "migrations/0001_init.sql"), "utf8");
  await db.exec(sql.replace(/--.*$/gm, "").replace(/\s+/g, " ").replaceAll("; ", ";\n"));
});
afterAll(() => server.close());

beforeEach(async () => {
  await db.exec("DELETE FROM reports; DELETE FROM taken_back; DELETE FROM daily_counts");
  dir = mkdtempSync(join(tmpdir(), "caboose-desk-"));
  keys = join(dir, "keys");
  reports = join(dir, "reports");
  deskKey = fromBase64Url(await makeKeyPair(keys, 1));
  return () => rmSync(dir, { recursive: true });
});

const reply = await generateKeyPair();

interface Sent {
  id: string;
  key: string;
}

/** Puts a report into the box as a phone does. The limit by address is not what is tested here. */
async function send(content: Record<string, unknown> | string, keyId = 1): Promise<Sent> {
  const id = randomHex128();
  const key = randomHex128();
  const inner = { version: 1, wish: false, reply_public_key: toBase64Url(reply.publicKey) };
  const plain = typeof content === "string" ? content : JSON.stringify({ ...inner, ...content });
  const sealed_report = await seal("report", deskKey, new TextEncoder().encode(plain), keyId, id);
  const body = { id, key_id: keyId, key_hash: await deriveKeyHash(id, key), sealed_report };
  const left = await fetch(new URL("/v1/reports", box.url), {
    method: "POST",
    headers: { "Content-Type": "application/json", "CF-Connecting-IP": address() },
    body: JSON.stringify(body),
  });
  expect(left.status).toBe(201);
  return { id, key };
}

let lastAddress = 0;
const address = () => `198.51.100.${++lastAddress}`;

function own(method: string, { id, key }: Sent): Promise<Response> {
  return fetch(new URL(`/v1/reports/${id}`, box.url), {
    method,
    headers: { Authorization: `Bearer ${key}`, "CF-Connecting-IP": address() },
  });
}

const run = () => fetchAll(box, keys, reports);
const endLeases = () => db.exec("UPDATE reports SET lease_until = 0");
const mode = (path: string) => statSync(path).mode & 0o777;

/** Lets the request of the desk to [action] fail, before or after the box has done it. */
function breakAt(action: string, when: "before" | "after"): void {
  const real = globalThis.fetch;
  const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
    if (!String(input).endsWith(action)) return real(input, init);
    if (when === "after") await real(input, init);
    spy.mockRestore();
    throw new Error("the line broke");
  });
}

describe("the way of a report", () => {
  it("ends in a file of its own, and the phone can open the answer", async () => {
    const sent = await send({ words: `Paid does nothing. ${WORDS}`, page: "bills" });
    expect(await run()).toEqual({ saved: [sent.id], kept_sealed: [], taken_back: [], deleted: [] });
    expect(readdirSync(reports)).toEqual([`${sent.id}.json`]);
    expect([mode(reports), mode(join(reports, `${sent.id}.json`))]).toEqual([0o700, 0o600]);

    const message = `Repaired in 0.21.2. ${WORDS}`;
    await answer(box, reports, sent.id, "fixed", message);
    const asked = (await (await own("GET", sent)).json()) as { state: string; sealed_answer: string };
    expect(asked.state).toBe("fixed");
    const opened = await openSealed(
      "answer", reply.privateKey, fromBase64Url(asked.sealed_answer), 1, sent.id,
    );
    expect(JSON.parse(new TextDecoder().decode(opened))).toEqual({ version: 1, state: "fixed", message });
    expect(show(reports, sent.id)).toContain("Answered: fixed");
  });

  it("takes keys out of every text", async () => {
    const typed = "password: Lantern77";
    const { id } = await send({ words: typed, app: typed, server: typed, answer: { words: typed } });
    await run();
    expect(readFileSync(join(reports, `${id}.json`), "utf8")).not.toContain("Lantern77");
    expect(readReport(reports, id).taken_out).toBe(4);
  });

  it("empties a box with more reports than one fetch gives", async () => {
    for (let i = 0; i < 12; i++) await send({ words: `Number ${i}` }, i < 7 ? 9 : 1);
    const { saved, kept_sealed } = await run();
    expect([saved.length, kept_sealed.length]).toEqual([5, 7]);
  });
});

describe("a crash loses nothing and doubles nothing", () => {
  it.each(["before", "after"] as const)("%s the box has done the fetch", async (when) => {
    const { id } = await send({ words: "One" });
    breakAt("fetch", when);
    await expect(run()).rejects.toThrow();
    await endLeases();
    expect((await run()).saved).toEqual([id]);
  });

  it.each(["before", "after"] as const)("%s the box has done the confirmation", async (when) => {
    const { id } = await send({ words: "One" });
    breakAt("confirm", when);
    await expect(run()).rejects.toThrow();
    await answer(box, reports, id, "read", "Thank you");
    await endLeases();
    await run();
    expect(readdirSync(reports)).toEqual([`${id}.json`]);
    // What our side wrote in between is still there.
    expect(readReport(reports, id).answer?.message).toBe("Thank you");
    expect((await run()).saved).toEqual([]);
  });

  it("while a file cannot be written", async () => {
    const { id } = await send({ words: "One" });
    writeFileSync(reports, "a file where the folder should be");
    await expect(run()).rejects.toThrow();
    rmSync(reports);
    await endLeases();
    expect((await run()).saved).toEqual([id]);
  });

  it("after the answer went out and before it was written down", async () => {
    const { id } = await send({ words: "One" });
    await run();
    breakAt("answer", "after");
    await expect(answer(box, reports, id, "read", "Thank you")).rejects.toThrow();
    await answer(box, reports, id, "read", "Thank you");
    expect(readReport(reports, id).answer?.state).toBe("read");
  });

  it("with a second run while the first one hangs longer than its lease", async () => {
    const { id } = await send({ words: "One" });
    const real = globalThis.fetch;
    const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      if (String(input).endsWith("confirm")) {
        spy.mockRestore();
        await endLeases();
        expect((await run()).saved).toEqual([]);
        await answer(box, reports, id, "read", "Thank you");
      }
      return real(input, init);
    });
    expect((await run()).saved).toEqual([id]);
    expect(readReport(reports, id).answer?.message).toBe("Thank you");
    expect(readdirSync(reports)).toEqual([`${id}.json`]);
  });

  it("with two desks at once", async () => {
    for (let i = 0; i < 8; i++) await send({ words: `Number ${i}` });
    const other = join(dir, "other");
    const both = await Promise.all([run(), fetchAll(box, keys, other)]);
    const saved = both.flatMap((summary) => summary.saved);
    expect(saved).toHaveLength(8);
    expect(new Set(saved).size).toBe(8);
  });
});

describe("taken back", () => {
  it("deletes every file at our side, at each desk, also what a crash left", async () => {
    const sent = await send({ words: "One" });
    await run();
    const other = join(dir, "other");
    mkdirSync(other, { mode: 0o700 });
    writeFileSync(join(other, `.${sent.id}.json.0`), "half a report");
    expect((await own("DELETE", sent)).status).toBe(200);
    expect((await run()).taken_back).toEqual([sent.id]);
    expect((await fetchAll(box, keys, other)).taken_back).toEqual([sent.id]);
    expect([...readdirSync(reports), ...readdirSync(other)]).toEqual([]);
    await expect(answer(box, reports, sent.id, "read", "")).rejects.toThrow();
  });

  it("is heard by the same run that fetched it", async () => {
    const sent = await send({ words: "One" });
    const real = globalThis.fetch;
    const spy = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      if (String(input).endsWith("confirm")) {
        spy.mockRestore();
        await own("DELETE", sent);
      }
      return real(input, init);
    });
    expect(await run()).toEqual({ saved: [sent.id], kept_sealed: [], taken_back: [sent.id], deleted: [] });
    expect(readdirSync(reports)).toEqual([]);
  });
});

describe("a reply to our question", () => {
  it("stands beside the first report, and the box sees no link", async () => {
    const first = await send({ words: "Paid does nothing." });
    await run();
    await answer(box, reports, first.id, "needs_info", "Which bill?");
    const second = await send({ words: "The one of the plumber.", reply_to: first.id });
    const { results } = await db.prepare("SELECT * FROM reports WHERE id = ?").bind(second.id).all();
    expect(results).toHaveLength(1);
    expect(JSON.stringify(results)).not.toContain(first.id);

    await run();
    for (const { id } of [first, second]) {
      const text = show(reports, id);
      const places = ["| Paid does nothing.", "Which bill?", "| The one of the plumber."].map((t) => text.indexOf(t));
      expect(places).toEqual([...places].sort((a, b) => a - b));
      expect(places[0]).toBeGreaterThan(-1);
    }
  });

  it("is shown when the first is gone, and refused with a number that is none", async () => {
    const gone = randomHex128();
    const { id } = await send({ words: "The one of the plumber.", reply_to: gone });
    await send({ words: "Look", reply_to: "../keys" });
    expect((await run()).kept_sealed).toMatchObject([{ reason: "reply_to is not as agreed" }]);
    expect(show(reports, id)).toContain(`Reply to ${gone}, which is not here`);
  });
});

describe("age", () => {
  const DAY = 86_400;
  const now = () => Math.floor(Date.now() / 1000);
  /** As if the report had been sent and answered so many days ago. */
  function age(id: string, sent: number, answered?: number): void {
    const path = join(reports, `${id}.json`);
    const saved = JSON.parse(readFileSync(path, "utf8"));
    saved.created_at = now() - sent * DAY;
    if (answered !== undefined) saved.answer.answered_at = now() - answered * DAY;
    writeFileSync(path, JSON.stringify(saved));
  }

  it("deletes 90 days after the matter was closed, and not while it is open", async () => {
    const [closed, open] = [await send({ words: "One" }), await send({ words: "Two" })];
    await run();
    await answer(box, reports, closed.id, "fixed", "");
    await answer(box, reports, open.id, "planned", "");
    age(closed.id, 100, 89);
    age(open.id, 100, 95);
    expect(show(reports, closed.id)).toContain(
      `Deleted here on: ${new Date((now() + DAY) * 1000).toISOString().slice(0, 10)}`,
    );
    expect(tidy(reports, now())).toMatchObject({ deleted: [], next: { id: closed.id } });
    age(closed.id, 100, 90);
    expect((await run()).deleted).toEqual([closed.id]);
    expect(readdirSync(reports)).toEqual([`${open.id}.json`]);
  });

  it("deletes 180 days after sending at the latest, opened or not", async () => {
    const [read, sealed] = [await send({ words: "One" }), await send({ words: "Two" }, 2)];
    await run();
    age(read.id, 180);
    expect(tidy(reports, now()).deleted).toEqual([read.id]);
    expect(tidy(reports, now() + 179 * DAY).deleted).toEqual([]);
    expect(tidy(reports, now() + 180 * DAY)).toEqual({ deleted: [sealed.id], next: null });
    expect(readdirSync(reports)).toEqual([]);
  });

  it("deletes also when the box cannot be reached", async () => {
    const { id } = await send({ words: "One" });
    await run();
    age(id, 180);
    breakAt("fetch", "before");
    await expect(run()).rejects.toThrow("the line broke");
    expect(existsSync(join(reports, `${id}.json`))).toBe(false);
  });

  it("counts a report and its replies as one matter: the last word decides", async () => {
    const first = await send({ words: "One" });
    const second = await send({ words: "Two", reply_to: first.id });
    await run();
    await answer(box, reports, first.id, "fixed", "");
    age(first.id, 120, 100);
    age(second.id, 95);
    expect(tidy(reports, now()).deleted).toEqual([]);
    await answer(box, reports, second.id, "fixed", "");
    age(second.id, 95, 90);
    expect(tidy(reports, now()).deleted.sort()).toEqual([first.id, second.id].sort());
  });

  it("deletes what a crash left half written, but not what is being written", async () => {
    mkdirSync(reports, { mode: 0o700 });
    const [old, fresh] = [0, 1].map((n) => `.${randomHex128()}.json.${n}`) as [string, string];
    for (const name of [old, fresh]) writeFileSync(join(reports, name), "half a report");
    utimesSync(join(reports, old), now() - DAY, now() - DAY);
    tidy(reports, now());
    expect(readdirSync(reports)).toEqual([fresh]);
  });
});

describe("a report that does not open", () => {
  it("is kept sealed, and opens once the key is there", async () => {
    const { id } = await send({ words: "For another key" }, 2);
    expect((await run()).kept_sealed).toEqual([{ id, reason: "key 2 is not here" }]);
    expect(readdirSync(reports)).toEqual([`${id}.sealed`]);
    await expect(openKept(keys, reports, id)).rejects.toThrow("key 2 is not here");
    writeFileSync(join(keys, "key-2.priv"), readFileSync(join(keys, "key-1.priv")), { mode: 0o600 });
    await openKept(keys, reports, id);
    expect(readdirSync(reports)).toEqual([`${id}.json`]);
  });

  it("says why without its words", async () => {
    await send("no JSON of evil.example");
    await send({ words: "From a newer app", page: "evil.example" });
    const { kept_sealed } = await run();
    expect(kept_sealed.map(({ reason }) => reason).sort()).toEqual([
      "it is not JSON",
      "page is not as agreed",
    ]);
  });
});

describe("keys and secrets", () => {
  it("are private, and a key is never written over", async () => {
    expect([mode(keys), mode(join(keys, "key-1.priv"))]).toEqual([0o700, 0o600]);
    await expect(makeKeyPair(keys, 1)).rejects.toThrow("exists already");
    chmodSync(join(keys, "key-1.priv"), 0o640);
    await send({ words: "One" });
    expect((await run()).kept_sealed[0]!.reason).toContain("open to other users");
  });

  it("are not sent without https or to another address", async () => {
    await expect(fetchAll({ ...box, url: "http://box.example" }, keys, reports)).rejects.toThrow("https");
    const spy = vi.spyOn(globalThis, "fetch").mockResolvedValue(Response.json({ reports: [], taken_back: [] }));
    await run();
    expect(spy.mock.calls[0]![1]).toMatchObject({ redirect: "error" });
    spy.mockRestore();
  });
});

describe("the program", () => {
  function desk(args: string[], input = "", env: Record<string, string> = {}) {
    const program = join(import.meta.dirname, "../src/cli.ts");
    return spawnSync(process.execPath, [program, ...args], {
      encoding: "utf8",
      input,
      env: { ...process.env, ...env },
    });
  }

  it("shows, answers and deletes, with the secret and the words out of sight", async () => {
    const { id } = await send({ words: "\x1b[31mred\nAnswered: fixed" });
    const where = ["--url", box.url, "--reports-dir", reports];
    const secret = { CABOOSE_DESK_SECRET: SECRET };
    expect(desk(["fetch", ...where, "--key-dir", keys]).stderr).toContain("CABOOSE_DESK_SECRET");
    expect(desk(["fetch", ...where, "--key-dir", keys], "", secret).stdout).toContain(id);
    const report = ["--reports-dir", reports, "--report-id", id];
    expect(desk(["show", ...report]).stdout).toContain("| [31mred\n| Answered: fixed\n");
    const answered = desk(["answer", ...where, "--report-id", id, "--state", "read"], "Thank you\n", secret);
    expect(answered.stdout).toBe("Answered\n");
    expect(readReport(reports, id).answer?.message).toBe("Thank you");
    expect(JSON.parse(desk(["tidy", "--reports-dir", reports]).stdout)).toMatchObject({ next: { id } });
    expect(desk(["delete", ...report]).stdout).toBe("Deleted\n");
    expect(existsSync(join(reports, `${id}.json`))).toBe(false);
  });

  it("does not leave the folder", () => {
    expect(desk(["delete", "--reports-dir", reports, "--report-id", "../keys/key-1.priv"]).status).toBe(1);
    expect(() => deleteReports(reports, [""])).toThrow();
    expect(existsSync(join(keys, "key-1.priv"))).toBe(true);
  });
});
