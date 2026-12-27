export const MIN_SEALED_BYTES = 48; // 32 bytes of X25519 key and 16 bytes of AES-GCM tag
export const MAX_SEALED_REPORT_BYTES = 131_072;
export const MAX_SEALED_ANSWER_BYTES = 8_192;

/** Lengths of text are in UTF-16 units, as `length` counts in TypeScript and Kotlin. */
export const MAX_WORDS_CHARS = 10_000;
export const MAX_ANSWER_WORDS_CHARS = 20_000;
export const MAX_MESSAGE_CHARS = 2_000;

export const DAILY_REPORT_CAP = 300;
/** How long a sealed report waits for our side. */
export const SEALED_SECONDS = 30 * 86_400;
/** How long its number, state and answer stay, from sending on. Our side keeps nothing longer either. */
export const REPORT_SECONDS = 180 * 86_400;
/** How long our side is told that a report was taken back. */
export const TAKEN_BACK_SECONDS = 30 * 86_400;
export const LEASE_SECONDS = 300;
/** What one fetch hands over. More would not fit the 10 ms of computing time of the free plan. */
export const REPORTS_PER_FETCH = 5;

export const ANSWER_STATES = [
  "read",
  "needs_info",
  "there_already",
  "planned",
  "wont_do",
  "fixed",
] as const;
export type AnswerState = (typeof ANSWER_STATES)[number];
export type ReportState = "waiting" | "received" | "lost" | AnswerState;
export type SealPurpose = "report" | "answer";

const HEX_128_RE = /^[0-9a-f]{32}$/;
const HEX_256_RE = /^[0-9a-f]{64}$/;
const MAX_KEY_ID = 2_147_483_647;
const textEncoder = new TextEncoder();

export function isAnswerState(value: unknown): value is AnswerState {
  return (ANSWER_STATES as readonly unknown[]).includes(value);
}

export function isValidKeyId(value: unknown): value is number {
  return Number.isInteger(value) && (value as number) >= 1 && (value as number) <= MAX_KEY_ID;
}

function toHex(bytes: Uint8Array): string {
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, "0")).join("");
}

/** The form of the number of a report, of its key and of a lease: 128 bits as hex. */
export function isHex128(value: unknown): value is string {
  return typeof value === "string" && HEX_128_RE.test(value);
}

export function isValidKeyHash(value: unknown): value is string {
  return typeof value === "string" && HEX_256_RE.test(value);
}

/** Whether [value] is a JSON object that has no other fields than [allowed]. */
export function isObjectWithOnly(
  value: unknown,
  allowed: readonly string[],
): value is Record<string, unknown> {
  return (
    typeof value === "object" &&
    value !== null &&
    !Array.isArray(value) &&
    Object.keys(value).every((key) => allowed.includes(key))
  );
}

/** The `info` and the additional data of HPKE. Both name what is sealed, so nothing can be exchanged. */
export function sealContext(
  part: "info" | "aad",
  purpose: SealPurpose,
  keyId: number,
  reportId: string,
): Uint8Array<ArrayBuffer> {
  if (!isValidKeyId(keyId)) throw new Error("Invalid key id");
  if (!isHex128(reportId)) throw new Error("Invalid report id");
  return new Uint8Array(
    textEncoder.encode(`caboose-report-box-v1|${part}|${purpose}|${keyId}|${reportId}`),
  );
}

export async function deriveKeyHash(reportId: string, reportKey: string): Promise<string> {
  if (!isHex128(reportId)) throw new Error("Invalid report id");
  if (!isHex128(reportKey)) throw new Error("Invalid report key");
  const data = textEncoder.encode(`caboose-report-key-v1:${reportId}:${reportKey}`);
  return toHex(new Uint8Array(await crypto.subtle.digest("SHA-256", data)));
}

export function randomHex128(): string {
  return toHex(crypto.getRandomValues(new Uint8Array(16)));
}
