/** Everything that steers a terminal or turns the direction of text: control characters, but for tab and new line, and marks of direction. */
const STEERS_RE =
  /[\x00-\x08\x0b-\x1f\x7f-\x9f\u061c\u200e\u200f\u2028-\u202e\u2066-\u2069]/g;

/** Text of a stranger on one line of a terminal. */
export function oneLine(text: string): string {
  return text.replace(/[\r\n\t]+/g, " ").replace(STEERS_RE, "");
}

/** Text of a stranger over several lines. Each starts with a bar, so that none can pass for a line of ours. */
export function quoted(text: string): string {
  return text
    .split("\n")
    .map((line) => `| ${line.replace(/\t/g, "  ").replace(STEERS_RE, "")}`)
    .join("\n");
}

/** JSON that is harmless when somebody shows the file with `cat`. It reads back as the same text. */
export function printableJson(value: unknown): string {
  const escape = (c: string) => `\\u${c.charCodeAt(0).toString(16).padStart(4, "0")}`;
  return JSON.stringify(value, null, 2).replace(STEERS_RE, escape);
}
