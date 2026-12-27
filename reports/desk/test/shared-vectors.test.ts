import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { describe, expect, it } from "vitest";
import { deriveKeyHash, sealContext } from "../../shared/protocol.ts";
import { fromBase64Url, openSealed } from "../src/seal.ts";
import { checkReport } from "../src/validate.ts";

const VECTORS_PATH = resolve(import.meta.dirname, "../../../android/app/src/test/resources/report-box.json");

interface ReportBoxVectors {
  warning: string;
  suite: {
    mode: number;
    kem_id: number;
    kdf_id: number;
    aead_id: number;
    kem: string;
    kdf: string;
    aead: string;
  };
  key_hash_cases: Array<{
    report_id: string;
    report_key: string;
    hash: string;
  }>;
  context_cases: Array<{
    purpose: "report" | "answer";
    key_id: number;
    report_id: string;
    info: string;
    aad: string;
  }>;
  test_keys: {
    note: string;
    desk_key_id: number;
    desk_public_b64u: string;
    desk_private_b64u: string;
    reply_public_b64u: string;
    reply_private_b64u: string;
  };
  sealed_reports: Array<{
    id: string;
    report_id: string;
    key_id: number;
    sealed_report_b64u: string;
    plaintext_utf8: string;
  }>;
  sealed_answers: Array<{
    id: string;
    report_id: string;
    key_id: number;
    sealed_answer_b64u: string;
    plaintext_utf8: string;
  }>;
  negative_cases: Array<{
    id: string;
    kind: "report" | "answer";
    report_id: string;
    key_id: number;
    sealed_b64u: string;
    private_b64u: string;
  }>;
}

describe("shared report-box.json vectors", () => {
  it("matches every key hash, context string, seal/open case and negative case", async () => {
    const vectors = JSON.parse(readFileSync(VECTORS_PATH, "utf8")) as ReportBoxVectors;
    expect(vectors.warning).toContain("TEST KEYS ONLY");
    expect(vectors.suite.kem_id).toBe(0x0020);
    expect(vectors.suite.kdf_id).toBe(0x0001);
    expect(vectors.suite.aead_id).toBe(0x0002);

    for (const c of vectors.key_hash_cases) {
      expect(await deriveKeyHash(c.report_id, c.report_key)).toBe(c.hash);
    }

    for (const c of vectors.context_cases) {
      expect(new TextDecoder().decode(sealContext("info", c.purpose, c.key_id, c.report_id))).toBe(c.info);
      expect(new TextDecoder().decode(sealContext("aad", c.purpose, c.key_id, c.report_id))).toBe(c.aad);
    }

    const deskPriv = fromBase64Url(vectors.test_keys.desk_private_b64u);
    for (const r of vectors.sealed_reports) {
      const pt = await openSealed("report", deskPriv, fromBase64Url(r.sealed_report_b64u), r.key_id, r.report_id);
      expect(new TextDecoder().decode(pt)).toBe(r.plaintext_utf8);
      checkReport(JSON.parse(r.plaintext_utf8));
    }

    const replyPriv = fromBase64Url(vectors.test_keys.reply_private_b64u);
    for (const a of vectors.sealed_answers) {
      const pt = await openSealed("answer", replyPriv, fromBase64Url(a.sealed_answer_b64u), a.key_id, a.report_id);
      expect(new TextDecoder().decode(pt)).toBe(a.plaintext_utf8);
    }

    for (const n of vectors.negative_cases) {
      const priv = fromBase64Url(n.private_b64u);
      await expect(
        openSealed(n.kind, priv, fromBase64Url(n.sealed_b64u), n.key_id, n.report_id),
      ).rejects.toThrow();
    }
  });
});
