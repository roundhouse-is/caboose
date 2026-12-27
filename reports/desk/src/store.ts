import {
  closeSync,
  existsSync,
  fsyncSync,
  mkdirSync,
  openSync,
  readFileSync,
  readdirSync,
  renameSync,
  rmSync,
  statSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";
import {
  REPORT_SECONDS,
  isHex128,
  isValidKeyId,
  randomHex128,
  type AnswerState,
} from "../../shared/protocol.ts";
import { printableJson } from "./sanitize.ts";
import { fromBase64Url, generateKeyPair, toBase64Url } from "./seal.ts";
import type { OpenedReport } from "./validate.ts";

export interface SavedReport {
  id: string;
  key_id: number;
  created_at: number;
  /** How many keys and codes were taken out here, after what the phone took out. */
  taken_out: number;
  report: OpenedReport;
  answer?: { state: AnswerState; message: string; answered_at: number };
}

/** A report that could not be opened. It stays sealed here, since the box gives it only once. */
export interface SealedReport {
  id: string;
  key_id: number;
  created_at: number;
  sealed_report: string;
  reason: string;
}

function refuseIfOpenToOthers(path: string): void {
  if ((statSync(path).mode & 0o077) !== 0) {
    throw new Error(`${path} is open to other users. Take their rights away first`);
  }
}

function privateFolder(dir: string): void {
  mkdirSync(dir, { recursive: true, mode: 0o700 });
  refuseIfOpenToOthers(dir);
}

function sync(path: string): void {
  const file = openSync(path, "r");
  try {
    fsyncSync(file);
  } finally {
    closeSync(file);
  }
}

/** On the disk, whole, before it returns: the box deletes its copy after that. */
function writeWhole(dir: string, name: string, text: string): void {
  privateFolder(dir);
  const unfinished = join(dir, `.${name}.${randomHex128()}`);
  writeFileSync(unfinished, text, { mode: 0o600, flag: "wx", flush: true });
  renameSync(unfinished, join(dir, name));
  sync(dir);
}

const KINDS = { opened: "json", sealed: "sealed" } as const;

function pathOf(dir: string, id: string, kind: keyof typeof KINDS): string {
  if (!isHex128(id)) throw new Error("The number of a report has 32 lowercase hex characters");
  return join(dir, `${id}.${KINDS[kind]}`);
}

export function hasReport(dir: string, id: string): boolean {
  return existsSync(pathOf(dir, id, "opened"));
}

export function saveReport(dir: string, saved: SavedReport): void {
  writeWhole(dir, `${saved.id}.${KINDS.opened}`, `${printableJson(saved)}\n`);
  const sealed = pathOf(dir, saved.id, "sealed");
  if (existsSync(sealed)) unlinkSync(sealed);
}

export function saveSealed(dir: string, sealed: SealedReport): void {
  writeWhole(dir, `${sealed.id}.${KINDS.sealed}`, `${printableJson(sealed)}\n`);
}

export function readReport(dir: string, id: string): SavedReport {
  return JSON.parse(readFileSync(pathOf(dir, id, "opened"), "utf8")) as SavedReport;
}

export function readSealed(dir: string, id: string): SealedReport {
  return JSON.parse(readFileSync(pathOf(dir, id, "sealed"), "utf8")) as SealedReport;
}

const isReply = ({ report }: SavedReport) => (report.reply_to === undefined ? 0 : 1);

/** Every report that is open here, the oldest first. In the same second the first one stands before its reply. */
function readAll(dir: string): SavedReport[] {
  if (!existsSync(dir)) return [];
  return readdirSync(dir)
    .filter((name) => /^[0-9a-f]{32}\.json$/.test(name))
    .map((name) => readReport(dir, name.slice(0, 32)))
    .sort((a, b) => a.created_at - b.created_at || isReply(a) - isReply(b));
}

/** A matter is a report and the replies to it, known by the number of the first. */
export function matterOf({ id, report }: SavedReport): string {
  return report.reply_to ?? id;
}

export function readMatter(dir: string, matter: string): SavedReport[] {
  return readAll(dir).filter((saved) => matterOf(saved) === matter);
}

/** These answers close a matter. */
const CLOSING: readonly AnswerState[] = ["there_already", "wont_do", "fixed"];
const DAY = 86_400;
const DAYS_AFTER_CLOSING = 90;
/** What a crash left half written goes after a day, when no run can be writing it any more. */
const UNFINISHED_SECONDS = DAY;

/** When the matter was closed. The last thing that happened decides, so a new reply opens it again. */
function closedAt(matter: SavedReport[]): number | null {
  const lastReport = Math.max(...matter.map((saved) => saved.created_at));
  const last = matter
    .flatMap(({ answer }) => (answer ? [answer] : []))
    .sort((a, b) => a.answered_at - b.answered_at)
    .at(-1);
  if (!last || last.answered_at < lastReport || !CLOSING.includes(last.state)) return null;
  return last.answered_at;
}

/** When a report is deleted here: 90 days after its matter was closed, 180 after sending at the latest. */
export function dueAt(saved: SavedReport, matter: SavedReport[]): number {
  const latest = saved.created_at + REPORT_SECONDS;
  const closed = closedAt(matter);
  return closed === null ? latest : Math.min(latest, closed + DAYS_AFTER_CLOSING * DAY);
}

export function dateOf(seconds: number): string {
  return new Date(seconds * 1000).toISOString().slice(0, 10);
}

export interface Tidied {
  deleted: string[];
  /** The report whose turn is next, and its day. */
  next: { id: string; on: string } | null;
}

/** Deletes the reports whose time is over, also those that never opened. */
export function tidy(dir: string, now: number): Tidied {
  if (!existsSync(dir)) return { deleted: [], next: null };
  const matters = Map.groupBy(readAll(dir), matterOf);
  const due = [...matters.values()].flatMap((matter) =>
    matter.map((saved) => ({ id: saved.id, at: dueAt(saved, matter) })),
  );
  for (const name of readdirSync(dir)) {
    if (/^[0-9a-f]{32}\.sealed$/.test(name)) {
      const { id, created_at } = readSealed(dir, name.slice(0, 32));
      due.push({ id, at: created_at + REPORT_SECONDS });
    } else if (name.startsWith(".")) {
      const age = now - statSync(join(dir, name)).mtimeMs / 1000;
      if (age >= UNFINISHED_SECONDS) rmSync(join(dir, name), { force: true });
    }
  }
  due.sort((a, b) => a.at - b.at);
  const next = due.find(({ at }) => at > now);
  return {
    deleted: deleteReports(dir, due.filter(({ at }) => at <= now).map(({ id }) => id)),
    next: next ? { id: next.id, on: dateOf(next.at) } : null,
  };
}

/** Deletes every file of these reports, also what a crash left unfinished. Gives those that had any. */
export function deleteReports(dir: string, ids: string[]): string[] {
  if (!ids.every(isHex128)) {
    throw new Error("The number of a report has 32 lowercase hex characters");
  }
  if (ids.length === 0 || !existsSync(dir)) return [];
  const wanted = new Set(ids);
  const deleted = new Set<string>();
  for (const name of readdirSync(dir)) {
    const id = /^\.?([0-9a-f]{32})\./.exec(name)?.[1];
    if (!id || !wanted.has(id)) continue;
    rmSync(join(dir, name), { force: true });
    deleted.add(id);
  }
  return [...deleted];
}

function keyPath(dir: string, keyId: number, half: "priv" | "pub"): string {
  if (!isValidKeyId(keyId)) throw new Error("The number of a key is a whole number from 1 on");
  return join(dir, `key-${keyId}.${half}`);
}

/** Never writes over a key: reports that wait for it could not be opened any more. */
export async function makeKeyPair(dir: string, keyId: number): Promise<string> {
  const path = keyPath(dir, keyId, "priv");
  privateFolder(dir);
  if (existsSync(path)) throw new Error(`Key ${keyId} exists already`);
  const pair = await generateKeyPair();
  const publicKey = toBase64Url(pair.publicKey);
  writeFileSync(path, `${toBase64Url(pair.privateKey)}\n`, { mode: 0o600, flag: "wx", flush: true });
  writeFileSync(keyPath(dir, keyId, "pub"), `${publicKey}\n`, { mode: 0o600, flush: true });
  sync(dir);
  return publicKey;
}

/** Null when this desk does not have it. */
export function loadPrivateKey(dir: string, keyId: number): Uint8Array<ArrayBuffer> | null {
  const path = keyPath(dir, keyId, "priv");
  if (!existsSync(path)) return null;
  refuseIfOpenToOthers(path);
  return fromBase64Url(readFileSync(path, "utf8").trim());
}
