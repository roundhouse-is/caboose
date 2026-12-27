import {
  MAX_SEALED_ANSWER_BYTES,
  MAX_SEALED_REPORT_BYTES,
  deriveKeyHash,
  isHex128,
} from "../../shared/protocol.ts";
import { bearerToken, networkOf, sameText } from "./auth.ts";
import {
  answerReport,
  askReport,
  confirmReports,
  fetchReports,
  leaveReport,
  purgeExpired,
  takeBackReport,
} from "./storage.ts";
import { Refused, answerInput, confirmInput, leaveInput, readJson } from "./validate.ts";

export interface Env {
  DB: D1Database;
  LEAVE_LIMITER: RateLimit;
  READ_LIMITER: RateLimit;
  DESK_SECRET?: string;
}

const MIN_DESK_SECRET_LENGTH = 32;

/** The sealed text as base64url, and the other fields. */
const MAX_LEAVE_BODY_BYTES = Math.ceil((MAX_SEALED_REPORT_BYTES * 4) / 3) + 1_024;
const MAX_ANSWER_BODY_BYTES = Math.ceil((MAX_SEALED_ANSWER_BYTES * 4) / 3) + 1_024;
const MAX_CONFIRM_BODY_BYTES = 1_024;

const HEADERS = {
  "Content-Type": "application/json; charset=utf-8",
  "Cache-Control": "no-store",
  "X-Content-Type-Options": "nosniff",
};

function json(body: unknown, status = 200, more: Record<string, string> = {}): Response {
  return new Response(JSON.stringify(body), { status, headers: { ...HEADERS, ...more } });
}

function tryLater(status: number, error: string, seconds: number): Response {
  return json({ error, retry_after: seconds }, status, { "Retry-After": String(seconds) });
}

const notFound = () => new Refused(404, "not_found");
const rateLimited = () => tryLater(429, "rate_limited", 60);
const unixNow = () => Math.floor(Date.now() / 1000);

/** The address is the key of Cloudflare's counter for a minute. It is written nowhere else. */
async function mayPass(limiter: RateLimit, request: Request): Promise<boolean> {
  const key = networkOf(request.headers.get("CF-Connecting-IP"));
  return (await limiter.limit({ key })).success;
}

async function leave(request: Request, env: Env): Promise<Response> {
  if (!(await mayPass(env.LEAVE_LIMITER, request))) return rateLimited();
  const input = leaveInput(await readJson(request, MAX_LEAVE_BODY_BYTES));
  const now = unixNow();
  const left = await leaveReport(env.DB, input, now);
  switch (left.kind) {
    case "created":
    case "there":
      return json(
        { state: left.state, expires_at: left.expires_at },
        left.kind === "created" ? 201 : 200,
      );
    case "conflict":
      throw new Refused(409, "conflict");
    case "taken_back":
      throw new Refused(410, "taken_back");
    case "full":
      return tryLater(503, "box_full", 86_400 - (now % 86_400));
  }
}

/** Asks for a report, or takes it back. */
async function own(request: Request, env: Env, id: string): Promise<Response> {
  if (!(await mayPass(env.READ_LIMITER, request))) return rateLimited();
  const key = bearerToken(request);
  if (!isHex128(id) || !isHex128(key)) throw notFound();
  const keyHash = await deriveKeyHash(id, key);
  if (request.method === "DELETE") {
    if (!(await takeBackReport(env.DB, id, keyHash, unixNow()))) throw notFound();
    return json({ deleted: true });
  }
  const report = await askReport(env.DB, id, keyHash, unixNow());
  if (!report) throw notFound();
  return json(report);
}

async function desk(request: Request, env: Env, action: string): Promise<Response> {
  const secret = env.DESK_SECRET ?? "";
  if (secret.length < MIN_DESK_SECRET_LENGTH) throw new Refused(503, "unavailable");
  if (!(await sameText(bearerToken(request) ?? "", secret))) throw new Refused(401, "unauthorized");
  switch (action) {
    case "fetch":
      return json(await fetchReports(env.DB, unixNow()));
    case "confirm": {
      const reports = confirmInput(await readJson(request, MAX_CONFIRM_BODY_BYTES));
      return json({ confirmed: await confirmReports(env.DB, reports) });
    }
    default: {
      const input = answerInput(await readJson(request, MAX_ANSWER_BODY_BYTES));
      const now = unixNow();
      if (!(await answerReport(env.DB, input, now))) throw notFound();
      return json({ answered_at: now });
    }
  }
}

async function route(request: Request, env: Env): Promise<Response> {
  const { pathname } = new URL(request.url);
  const { method } = request;
  if (pathname === "/v1/reports" && method === "POST") return leave(request, env);

  const id = /^\/v1\/reports\/([^/]+)$/.exec(pathname)?.[1];
  if (id && (method === "GET" || method === "DELETE")) return own(request, env, id);

  const action = /^\/v1\/desk\/(fetch|confirm|answer)$/.exec(pathname)?.[1];
  if (action && method === "POST") return desk(request, env, action);

  throw notFound();
}

export default {
  async fetch(request, env): Promise<Response> {
    try {
      return await route(request, env);
    } catch (fault) {
      // Nothing about a request goes into a log, so a fault inside is only counted by its status.
      const refused = fault instanceof Refused ? fault : new Refused(503, "unavailable");
      return json({ error: refused.message }, refused.status);
    }
  },

  async scheduled(controller, env): Promise<void> {
    await purgeExpired(env.DB, Math.floor(controller.scheduledTime / 1000));
  },
} satisfies ExportedHandler<Env>;
