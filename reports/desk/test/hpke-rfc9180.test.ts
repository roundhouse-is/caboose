import { describe, expect, it } from "vitest";
import {
  AEAD_AES_128_GCM,
  AEAD_AES_256_GCM,
  CipherSuite,
  KDF_HKDF_SHA256,
  KDF_HKDF_SHA512,
  KEM_DHKEM_P521_HKDF_SHA512,
  KEM_DHKEM_X25519_HKDF_SHA256,
} from "hpke";

const fromHex = (hex: string) => new Uint8Array(Buffer.from(hex, "hex"));
const toHex = (bytes: Uint8Array) => Buffer.from(bytes).toString("hex");

describe("RFC 9180 official test vectors", () => {
  it("matches Appendix A.1.1 DHKEM(X25519, HKDF-SHA256), HKDF-SHA256, AES-128-GCM", async () => {
    const suite = new CipherSuite(
      KEM_DHKEM_X25519_HKDF_SHA256,
      KDF_HKDF_SHA256,
      AEAD_AES_128_GCM,
    );

    const info = fromHex("4f6465206f6e2061204772656369616e2055726e");
    const ikmR = fromHex("6db9df30aa07dd42ee5e8181afdb977e538f5e1fec8a06223f33f7013e525037");
    const expectedPkRm = "3948cfe0ad1ddb695d780e59077195da6c56506b027329794ab02bca80815c4d";
    const expectedSkRm = "4612c550263fc8ad58375df3f557aac531d26850903e55a9f23f21d8534e8ac8";
    const enc = fromHex("37fda3567bdbd628e88668c3c8d7e97d1d1253b6d4ea6d44c150f741f1bf4431");
    const ptHex = "4265617574792069732074727574682c20747275746820626561757479";

    const kpR = await suite.DeriveKeyPair(ikmR, true);
    expect(toHex(await suite.SerializePublicKey(kpR.publicKey))).toBe(expectedPkRm);
    expect(toHex(await suite.SerializePrivateKey(kpR.privateKey))).toBe(expectedSkRm);

    const ctx = await suite.SetupRecipient(kpR.privateKey, enc, { info });
    const vectors = [
      {
        seq: 0,
        aad: "436f756e742d30",
        ct: "f938558b5d72f1a23810b4be2ab4f84331acc02fc97babc53a52ae8218a355a96d8770ac83d07bea87e13c512a",
      },
      {
        seq: 1,
        aad: "436f756e742d31",
        ct: "af2d7e9ac9ae7e270f46ba1f975be53c09f8d875bdc8535458c2494e8a6eab251c03d0c22a56b8ca42c2063b84",
      },
      {
        seq: 2,
        aad: "436f756e742d32",
        ct: "498dfcabd92e8acedc281e85af1cb4e3e31c7dc394a1ca20e173cb72516491588d96a19ad4a683518973dcc180",
      },
    ];

    for (const v of vectors) {
      const opened = await ctx.Open(fromHex(v.ct), fromHex(v.aad));
      expect(toHex(opened)).toBe(ptHex);
    }

    // Export vector from A.1.1.2
    const exportedEmpty = await ctx.Export(new Uint8Array(0), 32);
    expect(toHex(exportedEmpty)).toBe(
      "3853fe2b4035195a573ffc53856e77058e15d9ea064de3e59f4961d0095250ee",
    );
    const exportedZero = await ctx.Export(fromHex("00"), 32);
    expect(toHex(exportedZero)).toBe(
      "2e8f0b54673c7029649d4eb9d5e33bf1872cf76d623ff164ac185da9e88c21a5",
    );
    const exportedCtx = await ctx.Export(fromHex("54657374436f6e74657874"), 32);
    expect(toHex(exportedCtx)).toBe(
      "e9e43065102c3836401bed8c3c3c75ae46be1639869391d62c61f1ec7af54931",
    );
  });

  it("matches Appendix A.6.1 DHKEM(P-521, HKDF-SHA512), HKDF-SHA512, AES-256-GCM", async () => {
    const suite = new CipherSuite(
      KEM_DHKEM_P521_HKDF_SHA512,
      KDF_HKDF_SHA512,
      AEAD_AES_256_GCM,
    );

    const info = fromHex("4f6465206f6e2061204772656369616e2055726e");
    const ikmR = fromHex(
      "2ad954bbe39b7122529f7dde780bff626cd97f850d0784a432784e69d86eccaade43b6c10a8ffdb94bf943c6da479db137914ec835a7e715e36e45e29b587bab3bf1",
    );
    const expectedPkRm =
      "0401b45498c1714e2dce167d3caf162e45e0642afc7ed435df7902ccae0e84ba0f7d373f646b7738bbbdca11ed91bdeae3cdcba3301f2457be452f271fa6837580e661012af49583a62e48d44bed350c7118c0d8dc861c238c72a2bda17f64704f464b57338e7f40b60959480c0e58e6559b190d81663ed816e523b6b6a418f66d2451ec64";
    const expectedSkRm =
      "01462680369ae375e4b3791070a7458ed527842f6a98a79ff5e0d4cbde83c27196a3916956655523a6a2556a7af62c5cadabe2ef9da3760bb21e005202f7b2462847";
    const enc = fromHex(
      "040138b385ca16bb0d5fa0c0665fbbd7e69e3ee29f63991d3e9b5fa740aab8900aaeed46ed73a49055758425a0ce36507c54b29cc5b85a5cee6bae0cf1c21f2731ece2013dc3fb7c8d21654bb161b463962ca19e8c654ff24c94dd2898de12051f1ed0692237fb02b2f8d1dc1c73e9b366b529eb436e98a996ee522aef863dd5739d2f29b0",
    );
    const ptHex = "4265617574792069732074727574682c20747275746820626561757479";

    const kpR = await suite.DeriveKeyPair(ikmR, true);
    expect(toHex(await suite.SerializePublicKey(kpR.publicKey))).toBe(expectedPkRm);
    expect(toHex(await suite.SerializePrivateKey(kpR.privateKey))).toBe(expectedSkRm);

    const ctx = await suite.SetupRecipient(kpR.privateKey, enc, { info });
    const vectors = [
      {
        aad: "436f756e742d30",
        ct: "170f8beddfe949b75ef9c387e201baf4132fa7374593dfafa90768788b7b2b200aafcc6d80ea4c795a7c5b841a",
      },
      {
        aad: "436f756e742d31",
        ct: "d9ee248e220ca24ac00bbbe7e221a832e4f7fa64c4fbab3945b6f3af0c5ecd5e16815b328be4954a05fd352256",
      },
      {
        aad: "436f756e742d32",
        ct: "142cf1e02d1f58d9285f2af7dcfa44f7c3f2d15c73d460c48c6e0e506a3144bae35284e7e221105b61d24e1c7a",
      },
    ];

    for (const v of vectors) {
      const opened = await ctx.Open(fromHex(v.ct), fromHex(v.aad));
      expect(toHex(opened)).toBe(ptHex);
    }
  });
});
