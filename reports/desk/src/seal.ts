import {
  AEAD_AES_256_GCM,
  CipherSuite,
  KDF_HKDF_SHA256,
  KEM_DHKEM_X25519_HKDF_SHA256,
} from "hpke";
import { MIN_SEALED_BYTES, sealContext, type SealPurpose } from "../../shared/protocol.ts";

/** Base mode of RFC 9180. A sealed text is the key of the sender, 32 bytes, and then the ciphertext with its tag. */
const suite = new CipherSuite(KEM_DHKEM_X25519_HKDF_SHA256, KDF_HKDF_SHA256, AEAD_AES_256_GCM);
const ENC_BYTES = 32;

export interface RawKeyPair {
  publicKey: Uint8Array<ArrayBuffer>;
  privateKey: Uint8Array<ArrayBuffer>;
}

export async function generateKeyPair(): Promise<RawKeyPair> {
  const pair = await suite.GenerateKeyPair(true);
  return {
    publicKey: new Uint8Array(await suite.SerializePublicKey(pair.publicKey)),
    privateKey: new Uint8Array(await suite.SerializePrivateKey(pair.privateKey)),
  };
}

export function toBase64Url(bytes: Uint8Array): string {
  return Buffer.from(bytes).toString("base64url");
}

/** Only the one way to write these bytes: without padding, and without bits left over. */
export function fromBase64Url(text: string): Uint8Array<ArrayBuffer> {
  const bytes = new Uint8Array(Buffer.from(text, "base64url"));
  if (toBase64Url(bytes) !== text) throw new Error("It is not base64url");
  return bytes;
}

export async function seal(
  purpose: SealPurpose,
  publicKey: Uint8Array,
  plain: Uint8Array,
  keyId: number,
  reportId: string,
): Promise<string> {
  const { encapsulatedSecret, ciphertext } = await suite.Seal(
    await suite.DeserializePublicKey(publicKey),
    plain,
    {
      info: sealContext("info", purpose, keyId, reportId),
      aad: sealContext("aad", purpose, keyId, reportId),
    },
  );
  const sealed = new Uint8Array(ENC_BYTES + ciphertext.byteLength);
  sealed.set(encapsulatedSecret, 0);
  sealed.set(ciphertext, ENC_BYTES);
  return toBase64Url(sealed);
}

export async function openSealed(
  purpose: SealPurpose,
  privateKey: Uint8Array,
  sealed: Uint8Array,
  keyId: number,
  reportId: string,
): Promise<Uint8Array<ArrayBuffer>> {
  if (sealed.byteLength < MIN_SEALED_BYTES) throw new Error("Too short");
  const plain = await suite.Open(
    await suite.DeserializePrivateKey(privateKey),
    sealed.subarray(0, ENC_BYTES),
    sealed.subarray(ENC_BYTES),
    {
      info: sealContext("info", purpose, keyId, reportId),
      aad: sealContext("aad", purpose, keyId, reportId),
    },
  );
  return new Uint8Array(plain);
}
