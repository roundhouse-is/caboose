import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { oneLine, printableJson, quoted } from "../src/sanitize.ts";
import { PAGES, checkReport } from "../src/validate.ts";

const reply_public_key = "PjkEuiTpe51jOTWgLECn06Es2OV-q86aAccdZM8siis";
const problem = {
  version: 1,
  wish: false,
  words: "The button Paid does nothing.",
  app: "Caboose 0.21.1, Pixel 9, Android 16",
  page: "bills",
  server: "Ollama, LFM3 8B",
  answer: { words: "The bill is paid.", picture: false },
  reply_public_key,
};

describe("the check of the fields", () => {
  it("takes what the apps send", () => {
    expect(checkReport(problem)).toEqual(problem);
    expect(checkReport({ version: 1, wish: true, words: "Blue.", reply_public_key })).toBeTruthy();
    expect(checkReport({ ...problem, words: "" })).toBeTruthy();
    expect(checkReport({ ...problem, words: "東".repeat(10_000) })).toBeTruthy();
  });

  it("knows the pages of both apps", () => {
    const path = new URL("../../../android/app/src/test/resources/reports.json", import.meta.url);
    const { pages } = JSON.parse(readFileSync(path, "utf8")) as { pages: { id: string }[] };
    expect(PAGES).toEqual(pages.map((page) => page.id));
  });

  it.each([
    ["an unknown field", { extra: 1 }],
    ["another version", { version: 2 }],
    ["an unknown page", { page: "The box in Orla's cellar" }],
    ["a page that is a list", { page: ["bills"] }],
    ["words that are too long", { words: "a".repeat(10_001) }],
    ["an answer that is too long", { answer: { words: "a".repeat(20_001) } }],
    ["an unknown field of the answer", { answer: { words: "a", link: "b" } }],
    ["a wish with a page", { wish: true, answer: undefined, server: undefined }],
    ["nothing said", { words: " ", answer: undefined }],
    ["a bad key", { reply_public_key: "bad" }],
    ["a key with padding", { reply_public_key: `${reply_public_key}=` }],
  ])("refuses %s", (_name, change) => {
    expect(() => checkReport({ ...problem, ...change })).toThrow();
  });

  it("refuses what is no object, and a field that hides as a prototype", () => {
    for (const other of [null, [], "text", 1]) expect(() => checkReport(other)).toThrow();
    const text = JSON.stringify(problem).replace("{", '{"__proto__":{"wish":true},');
    expect(() => checkReport(JSON.parse(text))).toThrow();
  });
});

describe("text of a stranger on a terminal", () => {
  const steers = "\x1b[31mred\x1b]8;;https://evil.example\x07link\x9b2J\r\x00\x7f\u202eback\u2066\u2028end";
  const control = /[\x00-\x09\x0b-\x1f\x7f-\x9f\u2028-\u202e\u2066-\u2069]/;

  it("steers nothing", () => {
    expect(oneLine(`a\n${steers}`)).not.toMatch(control);
    expect(oneLine(steers)).not.toContain("\n");
    expect(quoted(steers)).not.toMatch(control);
  });

  it("cannot pass for a line of ours", () => {
    expect(quoted("Hello\nAnswered: fixed\r\nReport: 1")).toBe(
      "| Hello\n| Answered: fixed\n| Report: 1",
    );
  });

  it("is harmless in the file too, and reads back the same", () => {
    const text = printableJson({ words: steers });
    expect(text).not.toMatch(control);
    expect(JSON.parse(text)).toEqual({ words: steers });
    expect(printableJson("Müller, 東京 🚂")).toBe('"Müller, 東京 🚂"');
  });
});
