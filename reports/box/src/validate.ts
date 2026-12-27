import {
  MAX_SEALED_ANSWER_BYTES,
  MAX_SEALED_REPORT_BYTES,
  MIN_SEALED_BYTES,
  REPORTS_PER_FETCH,
  isAnswerState,
  isHex128,
  isObjectWithOnly,
  isValidKeyHash,
  isValidKeyId,
  type AnswerState,
} from "../../shared/protocol.ts";

export interface LeaveInput {
  id: string;
  key_id: number;
  key_hash: string;
  sealed_report: string;
}

export interface FetchedReport {
  id: string;
  lease_id: string;
}

export interface AnswerInput {
  id: string;
  state: AnswerState;
  sealed_answer: string;
}

/** A request that is refused. The message is the `error` of the answer. */
export class Refused extends Error {
  readonly status: number;
  constructor(status: number, error: string) {
    super(error);
    this.status = status;
  }
}

const invalid = () => new Refused(400, "invalid_request");
const tooLarge = () => new Refused(413, "payload_too_large");

/** Reads JSON of at most [maxBytes] and stops as soon as there is more, whatever length was stated. */
export async function readJson(request: Request, maxBytes: number): Promise<unknown> {
  const type = (request.headers.get("Content-Type") ?? "").split(";")[0]!.trim().toLowerCase();
  if (type !== "application/json") throw new Refused(415, "unsupported_media_type");
  if (Number(request.headers.get("Content-Length")) > maxBytes) throw tooLarge();
  if (!request.body) throw invalid();

  const reader = request.body.getReader();
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let total = 0;
  let text = "";
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > maxBytes) {
        await reader.cancel();
        throw tooLarge();
      }
      text += decoder.decode(value, { stream: true });
    }
    return JSON.parse(text + decoder.decode());
  } catch (fault) {
    throw fault instanceof Refused ? fault : invalid();
  }
}

function sealedText(value: unknown, maxBytes: number): string {
  if (typeof value !== "string" || !/^[A-Za-z0-9_-]+$/.test(value)) throw invalid();
  const size = Math.floor((value.length * 3) / 4);
  if (size < MIN_SEALED_BYTES) throw invalid();
  if (size > maxBytes) throw tooLarge();
  return value;
}

export function leaveInput(body: unknown): LeaveInput {
  if (!isObjectWithOnly(body, ["id", "key_id", "key_hash", "sealed_report"])) throw invalid();
  const { id, key_id, key_hash } = body;
  if (!isHex128(id) || !isValidKeyId(key_id) || !isValidKeyHash(key_hash)) throw invalid();
  return { id, key_id, key_hash, sealed_report: sealedText(body.sealed_report, MAX_SEALED_REPORT_BYTES) };
}

export function confirmInput(body: unknown): FetchedReport[] {
  if (!isObjectWithOnly(body, ["reports"]) || !Array.isArray(body.reports)) throw invalid();
  if (body.reports.length > REPORTS_PER_FETCH) throw invalid();
  return body.reports.map((item: unknown) => {
    if (!isObjectWithOnly(item, ["id", "lease_id"])) throw invalid();
    const { id, lease_id } = item;
    if (!isHex128(id) || !isHex128(lease_id)) throw invalid();
    return { id, lease_id };
  });
}

export function answerInput(body: unknown): AnswerInput {
  if (!isObjectWithOnly(body, ["id", "state", "sealed_answer"])) throw invalid();
  const { id, state } = body;
  if (!isHex128(id) || !isAnswerState(state)) throw invalid();
  return { id, state, sealed_answer: sealedText(body.sealed_answer, MAX_SEALED_ANSWER_BYTES) };
}
