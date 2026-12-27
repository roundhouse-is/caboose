const HIDDEN = "[not kept]";
const TAKEN_OUT = "[taken out]";

const SECRET_PATTERNS = [
  /-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|$)/g,
  /\b(?:sk-[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|xox[abprs]-[A-Za-z0-9-]{10,}|AKIA[A-Z0-9]{16}|AIza[A-Za-z0-9_-]{30,}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]+)/g,
];

const MORE_PATTERNS =
  /\b(?:rh_|hf_|gsk_|glpat-|[sr]k_(?:live|test)_)[A-Za-z0-9_-]{16,}|(?<=\b[Bb]earer )[A-Za-z0-9._~+/=-]{16,}|(?<=:\/\/)[^\s/@:]*:[^\s/@]+(?=@)/g;

const NAMED_RE =
  /(\b(?:password|passwort|passwd|passcode|pin|secret|api[ _-]?key|access[ _-]?token)\b\\?"?\s*(?:is\s*)?[:=]\s*\\?"?)(?!\[(?:not|taken))([^\s"\\<,;}\]]{4,})/gi;

const FIELD =
  "(?:[\\w .-]{0,40}?(?:password|passwort|passwd|passphrase|passcode|secret|(?:api|secret|private|access)[ _-]?key|(?:access|refresh|auth|bearer|session|id)[ _-]?token)|(?:[\\w .-]{0,40}[ _.-])?(?:pin|pwd|otp))";
const FIELD_RE = new RegExp(
  `((\\\\*)"${FIELD}\\2"\\s*:\\s*\\2")(?!\\[(?:not|taken)|\\2").*?(?=(?<!\\\\)\\2"|$)`,
  "gis",
);

const LINK_RE = /https?:\/\/[^\s<>"')\]]+/g;
const SIGN_IN_RE =
  /(sign|log)[ _-]?in|(?<![a-z])(sign|log)[ _-]?on(?![a-z])|verif|confirm|reset|magic|token|otp|auth/i;
const INNER_RE = /(?<=[a-z0-9])(?=[A-Z])|%[0-9A-Fa-f]{2}/g;
const CODE_FIELD_RE = new RegExp(
  `[?&#;](?:${FIELD}|[\\w.-]{0,40}(?<!page)(?<!page[_.-])token|(?:auth|login)[_-]?key|(?:(?:verification|verify|activation|confirmation|confirm|reset|security|login|access|magic|invite|one[_-]?time|auth|sms|otp)[_-]?)?code)=[^&#;]`,
  "i",
);
const PACKED_RE = /%(?:25)*(3f|26|3d|23)|\\u00(26|3d)/gi;
const CODE_RE = /%[0-9A-Fa-f]{2}/g;
const SIGNS_RE = /[^A-Za-z0-9]+/;
const NO_SOUND_RE = /[b-df-hj-np-tv-xz]{5}/i;
const PIECE_RE = /[A-Za-z]+|[0-9]+/g;
const HUMP_RE = /[A-Z]?[a-z]+|[A-Z]+/g;
const RANDOM_THRESHOLD = 15;

const OTP_KEYWORD_RE =
  /\b(code|verification|one-time|otp|passcode|security code|sign in|login|log in)\b/gi;
const OTP_SHAPES = [
  /(?<![A-Za-z0-9/.:,\-$#£€])\d{4,8}(?![A-Za-z0-9/:\-]|[.,]\d)/g,
  /(?<![A-Za-z0-9])(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{6,8}(?![A-Za-z0-9])/g,
];
const PHONE_BEFORE_RE = /\d[ -]$/;
const PHONE_AFTER_RE = /^[ -]\d/;
const COUNT_BEFORE_RE = /(#|ref\.?:?\s?|\$)\s*$/i;
const COUNT_AFTER_RE = /^\s?(usd|eur|gbp|dollars?|euros?|%|am|pm)\b/i;

function escapeRegExp(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
}

function unpackUrl(url: string): string {
  return url.replace(PACKED_RE, (_m, g1?: string, g2?: string) => {
    const code = (g1 || g2 || "").toLowerCase();
    if (code === "3f") return "?";
    if (code === "26") return "&";
    if (code === "3d") return "=";
    return "#";
  });
}

function isWord(s: string): boolean {
  const pieces = s.match(PIECE_RE) ?? [];
  const letters = pieces.filter((p) => p.charCodeAt(0) > 57);
  if (letters.length === 0) return true;
  const first = letters[0]!;
  if (
    pieces.length > 2 ||
    letters.length > 1 ||
    (first.length >= RANDOM_THRESHOLD && NO_SOUND_RE.test(first))
  ) {
    return false;
  }
  const humps = (first.match(HUMP_RE) ?? []).map((h) => h.toLowerCase());
  return (
    humps.length === 1 ||
    (first.length >= 4 * humps.length && humps.filter((w) => !/[aeiouy]/.test(w)).length < 2)
  );
}

function holdsSecret(url: string): boolean {
  const schemeIdx = url.indexOf("://");
  if (schemeIdx < 0) return false;
  const segments = url
    .slice(schemeIdx + 3)
    .split(/[/?&=#]/)
    .slice(1);
  return segments.some((v) => {
    const parts = v
      .replace(CODE_RE, "-")
      .split(SIGNS_RE)
      .filter((p) => p.length > 0);
    const all = parts.reduce((sum, p) => sum + p.length, 0);
    const odd = parts.filter((p) => !isWord(p)).reduce((sum, p) => sum + p.length, 0);
    return odd >= RANDOM_THRESHOLD || (all >= RANDOM_THRESHOLD && odd * 5 >= all * 4);
  });
}

function signsIn(url: string): boolean {
  return (
    CODE_FIELD_RE.test(unpackUrl(url)) ||
    (SIGN_IN_RE.test(url.replace(INNER_RE, "-")) && holdsSecret(url))
  );
}

function otpCandidates(s: string): string[] {
  const found = new Set<string>();
  OTP_KEYWORD_RE.lastIndex = 0;
  let km: RegExpExecArray | null;
  while ((km = OTP_KEYWORD_RE.exec(s)) !== null) {
    const start = km.index + km[0].length;
    const window = s.slice(start, start + 80);
    for (const shape of OTP_SHAPES) {
      shape.lastIndex = 0;
      let m: RegExpExecArray | null;
      while ((m = shape.exec(window)) !== null) {
        const val = m[0];
        const before = window.slice(0, m.index);
        const after = window.slice(m.index + val.length);
        if (val.length === 4) {
          const year = Number.parseInt(val, 10);
          if (year >= 1990 && year <= 2100) continue;
        }
        if (
          PHONE_BEFORE_RE.test(before) ||
          PHONE_AFTER_RE.test(after) ||
          COUNT_BEFORE_RE.test(before) ||
          COUNT_AFTER_RE.test(after)
        ) {
          continue;
        }
        found.add(val);
      }
    }
  }
  return [...found];
}

function blankKeys(s: string): string {
  let out = s;
  for (const r of SECRET_PATTERNS) {
    out = out.replace(r, HIDDEN);
  }
  return out;
}

/** The same rules as `KeepRules.blank` on Android and `Kept.blank` on iPhone, held together by `reports.json`. */
function blankSecrets(s: string): string {
  const withLinks = blankKeys(s).replace(LINK_RE, (m) =>
    signsIn(m) && !m.includes("/[not") && !m.includes("/[taken")
      ? `${m.split("/").slice(0, 3).join("/")}/${HIDDEN}`
      : m,
  );
  const withoutLinks = withLinks.replace(LINK_RE, (m) => " ".repeat(m.length));
  let out = withLinks
    .replace(FIELD_RE, (_m, prefix: string) => `${prefix}${HIDDEN}`)
    .replace(NAMED_RE, (_m, prefix: string) => `${prefix}${HIDDEN}`);
  const codes = otpCandidates(withoutLinks).sort((a, b) => b.length - a.length);
  for (const code of codes) {
    const re = new RegExp(`(?<![A-Za-z0-9])${escapeRegExp(code)}(?![A-Za-z0-9])`, "g");
    out = out.replace(re, HIDDEN);
  }
  return out;
}

/** The second look for keys, passwords and codes, by the rules of `Report.clean` in the apps. */
export function takeOutSecrets(s: string): { text: string; count: number } {
  const parts = blankSecrets(s).replace(MORE_PATTERNS, HIDDEN).split(HIDDEN);
  return { text: parts.join(TAKEN_OUT), count: parts.length - 1 };
}
