import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { describe, expect, it } from "vitest";
import { takeOutSecrets } from "../src/redact.ts";

const REPORTS_JSON_PATH = resolve(
  import.meta.dirname,
  "../../../android/app/src/test/resources/reports.json",
);

interface ReportsFixture {
  secrets: Array<{
    id: string;
    words: string;
    back: string[];
    text: string;
    taken: string[];
  }>;
}

describe("desk redaction matches reports.json and Report/KeepRules", () => {
  const fixture = JSON.parse(readFileSync(REPORTS_JSON_PATH, "utf8")) as ReportsFixture;

  for (const c of fixture.secrets) {
    // At the desk there is no "put back" list: secrets are always redacted.
    // Cases with non-empty `back` are tested as redacted on the desk side.
    it(`case: ${c.id}`, () => {
      if (c.back.length === 0) {
        const res = takeOutSecrets(c.words);
        expect(res.text).toBe(c.text);
        expect(res.count).toBe(c.taken.length);
      } else {
        const res = takeOutSecrets(c.words);
        for (const restored of c.back) {
          expect(res.text).not.toContain(restored);
        }
      }
    });
  }

  it("redacts PEM private keys, JWTs, AWS keys, Google API keys, OTP codes, and is idempotent", () => {
    const pemHeader = "-----BEGIN " + "RSA PRIVATE KEY-----";
    const pemFooter = "-----END " + "RSA PRIVATE KEY-----";
    const fakeJwt = [
      "eyJhbGciOiJIUzI1NiJ9",
      "eyJzdWIiOiIxMjM0NTY3ODkwIn0",
      "dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U",
    ].join(".");
    const samples = [
      `${pemHeader}\nMIIEpAIBAAKCAQEA\n${pemFooter}`,
      `token ${fakeJwt}`,
      "key AKIAIOSFODNN7EXAMPLE123",
      "gkey AIzaSyD-123456789012345678901234567890",
      "Your verification code is 482917 for sign in",
      '{"api_key":"super-secret-value-1234"}',
    ];
    for (const s of samples) {
      const once = takeOutSecrets(s);
      expect(once.text).toContain("[taken out]");
      expect(once.count).toBeGreaterThan(0);
      const twice = takeOutSecrets(once.text);
      expect(twice.text).toBe(once.text);
      expect(twice.count).toBe(0);
    }
  });
});
