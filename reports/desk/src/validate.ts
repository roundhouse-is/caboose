import {
  MAX_ANSWER_WORDS_CHARS,
  MAX_WORDS_CHARS,
  isHex128,
  isObjectWithOnly,
} from "../../shared/protocol.ts";
import { fromBase64Url } from "./seal.ts";

/** The pages of `ReportPlace` in both apps, held to `reports.json` by a test. */
export const PAGES = [
  "chats", "chat", "live", "turn", "run", "files", "aboutMe", "folders", "newFolder", "folder",
  "trip", "bills", "bill", "health", "people", "shopping", "order", "watch", "mail", "server",
  "computer", "connections", "search", "mayDo", "lock", "instructions", "voice", "look", "backup",
  "skills", "suggestions", "browser", "bank", "scanning", "python", "news", "about",
];

const MAX_FACT_CHARS = 200;

export interface OpenedReport {
  version: 1;
  wish: boolean;
  words: string;
  app?: string;
  page?: string;
  server?: string;
  answer?: { words: string; picture?: boolean };
  reply_public_key: string;
  /** The number of the first report, when this one replies to a question of ours. */
  reply_to?: string;
}

const FIELDS = [
  "version", "wish", "words", "app", "page", "server", "answer", "reply_public_key", "reply_to",
];

function isText(value: unknown, max: number): value is string {
  return typeof value === "string" && value.length <= max;
}

function isPublicKey(value: unknown): boolean {
  try {
    return typeof value === "string" && fromBase64Url(value).byteLength === 32;
  } catch {
    return false;
  }
}

/** What the box cannot check, because it cannot read it. Throws with the name of the field, never with what stands in it. */
export function checkReport(report: unknown): OpenedReport {
  const need = (ok: boolean, field: string) => {
    if (!ok) throw new Error(`${field} is not as agreed`);
  };
  if (!isObjectWithOnly(report, FIELDS)) throw new Error("it has unknown fields");
  const { version, wish, words, app, page, server, answer, reply_public_key, reply_to } = report;
  need(version === 1, "version");
  need(typeof wish === "boolean", "wish");
  need(isText(words, MAX_WORDS_CHARS), "words");
  need(isPublicKey(reply_public_key), "reply_public_key");
  need(reply_to === undefined || isHex128(reply_to), "reply_to");
  need(app === undefined || isText(app, MAX_FACT_CHARS), "app");
  need(page === undefined || (!wish && PAGES.includes(page as string)), "page");
  need(server === undefined || (!wish && isText(server, MAX_FACT_CHARS)), "server");
  need(
    answer === undefined ||
      (!wish &&
        isObjectWithOnly(answer, ["words", "picture"]) &&
        isText(answer.words, MAX_ANSWER_WORDS_CHARS) &&
        (answer.picture === undefined || typeof answer.picture === "boolean")),
    "answer",
  );
  need((words as string).trim() !== "" || answer !== undefined, "words");
  return report as unknown as OpenedReport;
}
