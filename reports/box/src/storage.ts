import {
  DAILY_REPORT_CAP,
  LEASE_SECONDS,
  REPORTS_PER_FETCH,
  REPORT_SECONDS,
  SEALED_SECONDS,
  TAKEN_BACK_SECONDS,
  randomHex128,
  type ReportState,
} from "../../shared/protocol.ts";
import { sameText } from "./auth.ts";
import type { AnswerInput, FetchedReport, LeaveInput } from "./validate.ts";

export interface LeftReport {
  state: ReportState;
  expires_at: number;
}

export type LeaveOutcome =
  | ({ kind: "created" | "there" } & LeftReport)
  | { kind: "conflict" | "taken_back" | "full" };

/**
 * A report that nobody fetched in time did not reach us. Read from the time and not written down, so
 * that it holds to the second, and a late confirmation still makes it `received`.
 */
const STATE = `CASE WHEN state = 'waiting' AND created_at <= ? THEN 'lost' ELSE state END AS state`;

/** One batch is one transaction, so two requests at once cannot both take the last place of the day. */
export async function leaveReport(
  db: D1Database,
  input: LeaveInput,
  now: number,
): Promise<LeaveOutcome> {
  const day = new Date(now * 1000).toISOString().slice(0, 10);
  const expiresAt = now + REPORT_SECONDS;
  const [, , inserted, , found, takenBack] = await db.batch<Record<string, unknown>>([
    db.prepare("DELETE FROM reports WHERE id = ? AND expires_at <= ?").bind(input.id, now),
    db.prepare("INSERT OR IGNORE INTO daily_counts (day, count) VALUES (?, 0)").bind(day),
    db
      .prepare(
        `INSERT OR IGNORE INTO reports
           (id, key_id, key_hash, sealed_report, state, created_at, expires_at)
         SELECT ?1, ?2, ?3, ?4, 'waiting', ?5, ?6
         WHERE (SELECT count FROM daily_counts WHERE day = ?7) < ?8
           AND NOT EXISTS (SELECT 1 FROM taken_back WHERE id = ?1)`,
      )
      .bind(
        input.id,
        input.key_id,
        input.key_hash,
        input.sealed_report,
        now,
        expiresAt,
        day,
        DAILY_REPORT_CAP,
      ),
    // changes() is what the INSERT above did.
    db
      .prepare("UPDATE daily_counts SET count = count + 1 WHERE day = ? AND changes() = 1")
      .bind(day),
    db
      .prepare(`SELECT key_id, key_hash, ${STATE}, expires_at FROM reports WHERE id = ?`)
      .bind(now - SEALED_SECONDS, input.id),
    db.prepare("SELECT id FROM taken_back WHERE id = ?").bind(input.id),
  ]);

  if (inserted!.meta.changes === 1) {
    return { kind: "created", state: "waiting", expires_at: expiresAt };
  }
  const row = found!.results[0] as
    | (LeftReport & { key_id: number; key_hash: string })
    | undefined;
  if (row) {
    const same = await sameText(row.key_hash, input.key_hash);
    return same && row.key_id === input.key_id
      ? { kind: "there", state: row.state, expires_at: row.expires_at }
      : { kind: "conflict" };
  }
  return { kind: takenBack!.results.length > 0 ? "taken_back" : "full" };
}

export interface AskedReport extends LeftReport {
  sealed_answer: string | null;
  answered_at: number | null;
}

/** Null for a wrong key as for no such report, after the same work. */
export async function askReport(
  db: D1Database,
  id: string,
  keyHash: string,
  now: number,
): Promise<AskedReport | null> {
  const row = await db
    .prepare(
      `SELECT key_hash, ${STATE}, expires_at, sealed_answer, answered_at
       FROM reports WHERE id = ? AND expires_at > ?`,
    )
    .bind(now - SEALED_SECONDS, id, now)
    .first<AskedReport & { key_hash: string }>();
  if (!(await sameText(row?.key_hash ?? "", keyHash)) || !row) return null;
  const { state, expires_at, sealed_answer, answered_at } = row;
  return { state, expires_at, sealed_answer, answered_at };
}

export async function takeBackReport(
  db: D1Database,
  id: string,
  keyHash: string,
  now: number,
): Promise<boolean> {
  if (!(await askReport(db, id, keyHash, now))) return false;
  await db.batch([
    db
      .prepare("INSERT OR IGNORE INTO taken_back (id, expires_at) VALUES (?, ?)")
      .bind(id, now + TAKEN_BACK_SECONDS),
    db.prepare("DELETE FROM reports WHERE id = ?").bind(id),
  ]);
  return true;
}

export interface LeasedReport {
  id: string;
  key_id: number;
  sealed_report: string;
  created_at: number;
  lease_id: string;
}

/**
 * Hands out the oldest reports. A lease keeps them from a second run for a while. After it they come
 * again, so a crash before the confirmation loses nothing.
 *
 * The numbers taken back come with every fetch until they expire: a run that is still writing a
 * report could otherwise miss that it was taken back.
 */
export async function fetchReports(
  db: D1Database,
  now: number,
): Promise<{ reports: LeasedReport[]; taken_back: string[] }> {
  const [leased, takenBack] = await db.batch([
    db
      .prepare(
        `UPDATE reports SET lease_id = ?1, lease_until = ?2
         WHERE id IN (
           SELECT id FROM reports
           WHERE sealed_report IS NOT NULL AND created_at > ?5
             AND (lease_until IS NULL OR lease_until <= ?3)
           ORDER BY created_at LIMIT ?4
         )
         RETURNING id, key_id, sealed_report, created_at, lease_id`,
      )
      .bind(randomHex128(), now + LEASE_SECONDS, now, REPORTS_PER_FETCH, now - SEALED_SECONDS),
    // As one text: up to 9,000 rows of their own would take half of the computing time.
    db.prepare("SELECT group_concat(id) AS ids FROM taken_back WHERE expires_at > ?").bind(now),
  ]);
  const { ids } = takenBack!.results[0] as { ids: string | null };
  return {
    reports: leased!.results as LeasedReport[],
    taken_back: ids?.split(",") ?? [],
  };
}

/** Our side has the reports: what they say leaves the box. The rest stays for the answer. */
export async function confirmReports(db: D1Database, reports: FetchedReport[]): Promise<number> {
  if (reports.length === 0) return 0;
  const results = await db.batch(
    reports.map(({ id, lease_id }) =>
      db
        .prepare(
          `UPDATE reports
           SET sealed_report = NULL, lease_id = NULL, lease_until = NULL,
               state = CASE state WHEN 'waiting' THEN 'received' ELSE state END
           WHERE id = ? AND lease_id = ?`,
        )
        .bind(id, lease_id),
    ),
  );
  return results.reduce((sum, result) => sum + result.meta.changes, 0);
}

export async function answerReport(
  db: D1Database,
  input: AnswerInput,
  now: number,
): Promise<boolean> {
  const result = await db
    .prepare(
      "UPDATE reports SET state = ?, sealed_answer = ?, answered_at = ? WHERE id = ? AND expires_at > ?",
    )
    .bind(input.state, input.sealed_answer, now, input.id, now)
    .run();
  return result.meta.changes === 1;
}

export async function purgeExpired(db: D1Database, now: number): Promise<void> {
  const today = new Date(now * 1000).toISOString().slice(0, 10);
  await db.batch([
    // The lease stays, for a confirmation that is on its way.
    db
      .prepare(
        "UPDATE reports SET sealed_report = NULL WHERE sealed_report IS NOT NULL AND created_at <= ?",
      )
      .bind(now - SEALED_SECONDS),
    db.prepare("DELETE FROM reports WHERE expires_at <= ?").bind(now),
    db.prepare("DELETE FROM taken_back WHERE expires_at <= ?").bind(now),
    db.prepare("DELETE FROM daily_counts WHERE day < ?").bind(today),
  ]);
}
