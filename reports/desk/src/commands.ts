import { MAX_MESSAGE_CHARS, isHex128, isValidKeyId, type AnswerState } from "../../shared/protocol.ts";
import { takeOutSecrets } from "./redact.ts";
import { oneLine, quoted } from "./sanitize.ts";
import { fromBase64Url, openSealed, seal } from "./seal.ts";
import {
  dateOf,
  deleteReports,
  dueAt,
  hasReport,
  loadPrivateKey,
  matterOf,
  readMatter,
  readReport,
  readSealed,
  saveReport,
  saveSealed,
  tidy,
  type SavedReport,
} from "./store.ts";
import { checkReport, type OpenedReport } from "./validate.ts";

export interface Box {
  url: string;
  secret: string;
}

interface FetchedReport {
  id: string;
  key_id: number;
  sealed_report: string;
  created_at: number;
  lease_id: string;
}

async function post<T>(box: Box, action: string, body?: unknown): Promise<T> {
  const url = new URL(`/v1/desk/${action}`, box.url);
  const local = url.hostname === "127.0.0.1" || url.hostname === "localhost";
  if (url.protocol !== "https:" && !local) throw new Error("The address of the box needs https");
  const answer = await fetch(url, {
    method: "POST",
    headers: { Authorization: `Bearer ${box.secret}`, "Content-Type": "application/json" },
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    redirect: "error",
    signal: AbortSignal.timeout(60_000),
  });
  if (!answer.ok) throw new Error(`The box answered ${action} with ${answer.status}`);
  return (await answer.json()) as T;
}

/** Takes keys and codes out of every text that a person or the phone wrote. */
function withoutSecrets(report: OpenedReport): { report: OpenedReport; taken_out: number } {
  let count = 0;
  const clean = (text: string) => {
    const result = takeOutSecrets(text);
    count += result.count;
    return result.text;
  };
  const cleaned: OpenedReport = { ...report, words: clean(report.words) };
  if (report.app !== undefined) cleaned.app = clean(report.app);
  if (report.server !== undefined) cleaned.server = clean(report.server);
  if (report.answer) cleaned.answer = { ...report.answer, words: clean(report.answer.words) };
  return { report: cleaned, taken_out: count };
}

/** Throws with a reason of ours, never with words of the report. */
async function openReport(
  keyDir: string,
  sealed: { id: string; key_id: number; sealed_report: string; created_at: number },
): Promise<SavedReport> {
  const { id, key_id, created_at } = sealed;
  const key = loadPrivateKey(keyDir, key_id);
  if (!key) throw new Error(`key ${key_id} is not here`);
  let bytes: Uint8Array;
  try {
    bytes = await openSealed("report", key, fromBase64Url(sealed.sealed_report), key_id, id);
  } catch {
    throw new Error("it does not open with this key");
  }
  let content: unknown;
  try {
    content = JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(bytes));
  } catch {
    throw new Error("it is not JSON");
  }
  return { id, key_id, created_at, ...withoutSecrets(checkReport(content)) };
}

export interface FetchSummary {
  saved: string[];
  kept_sealed: { id: string; reason: string }[];
  taken_back: string[];
  /** Deleted here because their time was over. */
  deleted: string[];
}

/** Empties the box, and deletes here what is due, also when the box cannot be reached. */
export async function fetchAll(box: Box, keyDir: string, reportsDir: string): Promise<FetchSummary> {
  const summary: FetchSummary = { saved: [], kept_sealed: [], taken_back: [], deleted: [] };
  try {
    await emptyBox(box, keyDir, reportsDir, summary);
  } finally {
    summary.deleted = tidy(reportsDir, Math.floor(Date.now() / 1000)).deleted;
  }
  return summary;
}

/**
 * Empties the box. Each report is on the disk before the box is told to delete it. The last look
 * finds no report, but still hears what was taken back while this ran.
 */
async function emptyBox(
  box: Box,
  keyDir: string,
  reportsDir: string,
  summary: FetchSummary,
): Promise<void> {
  for (;;) {
    const { reports, taken_back } = await post<{ reports: FetchedReport[]; taken_back: string[] }>(
      box,
      "fetch",
    );
    summary.taken_back.push(...deleteReports(reportsDir, taken_back));
    if (reports.length === 0) return;

    for (const { id, key_id, sealed_report, created_at } of reports) {
      if (!isHex128(id) || !isValidKeyId(key_id) || !Number.isInteger(created_at)) throw new Error("The box sent something else");
      // A run that broke off had it already, and it may have been answered since.
      if (hasReport(reportsDir, id)) continue;
      const sealed = { id, key_id, sealed_report, created_at };
      let opened: SavedReport;
      try {
        opened = await openReport(keyDir, sealed);
      } catch (fault) {
        const reason = (fault as Error).message;
        saveSealed(reportsDir, { ...sealed, reason });
        summary.kept_sealed.push({ id, reason });
        continue;
      }
      saveReport(reportsDir, opened);
      summary.saved.push(id);
    }
    await post(box, "confirm", { reports: reports.map(({ id, lease_id }) => ({ id, lease_id })) });
  }
}

/** Tries a report again that was kept sealed: after an update, or with a key from the safe place. */
export async function openKept(keyDir: string, reportsDir: string, id: string): Promise<void> {
  saveReport(reportsDir, await openReport(keyDir, readSealed(reportsDir, id)));
}

/** The report with everything of the same matter, the oldest first. */
export function show(reportsDir: string, id: string): string {
  const matter = readMatter(reportsDir, matterOf(readReport(reportsDir, id)));
  const numbers = matter.map((saved) => saved.id);
  return matter
    .map((saved) => describe(saved, dueAt(saved, matter), numbers))
    .join("\n\n");
}

function describe(saved: SavedReport, due: number, here: string[]): string {
  const { id, created_at, taken_out, report, answer } = saved;
  const lines = [`Report: ${id}`, `Kind: ${report.wish ? "wish" : "problem"}`];
  if (report.reply_to !== undefined) {
    lines.push(`Reply to ${report.reply_to}${here.includes(report.reply_to) ? "" : ", which is not here"}`);
  }
  lines.push(`Sent on: ${dateOf(created_at)}`, `Deleted here on: ${dateOf(due)}`);
  if (taken_out > 0) lines.push(`Keys and codes taken out here: ${taken_out}`);
  if (report.app !== undefined) lines.push(`App, phone: ${oneLine(report.app)}`);
  if (report.page !== undefined) lines.push(`Page: ${report.page}`);
  if (report.server !== undefined) lines.push(`AI server: ${oneLine(report.server)}`);
  lines.push("Words of a stranger:", quoted(report.words));
  if (report.answer) lines.push("The answer it is about:", quoted(report.answer.words));
  if (answer) lines.push(`Answered: ${answer.state}`, "Our words:", quoted(answer.message));
  return lines.join("\n");
}

export async function answer(
  box: Box,
  reportsDir: string,
  id: string,
  state: AnswerState,
  message: string,
): Promise<void> {
  if (message.length > MAX_MESSAGE_CHARS) {
    throw new Error(`The answer is longer than ${MAX_MESSAGE_CHARS} characters`);
  }
  const saved = readReport(reportsDir, id);
  const sealed_answer = await seal(
    "answer",
    fromBase64Url(saved.report.reply_public_key),
    new TextEncoder().encode(JSON.stringify({ version: 1, state, message })),
    saved.key_id,
    id,
  );
  const { answered_at } = await post<{ answered_at: number }>(box, "answer", {
    id,
    state,
    sealed_answer,
  });
  saveReport(reportsDir, { ...saved, answer: { state, message, answered_at } });
}
