const textEncoder = new TextEncoder();

/** Compares in constant time, also when the lengths differ. */
export async function sameText(a: string, b: string): Promise<boolean> {
  const [hashA, hashB] = await Promise.all([
    crypto.subtle.digest("SHA-256", textEncoder.encode(a)),
    crypto.subtle.digest("SHA-256", textEncoder.encode(b)),
  ]);
  return crypto.subtle.timingSafeEqual(hashA, hashB);
}

/** The token of the one `Authorization: Bearer` header. Two headers arrive joined by a comma, which is refused. */
export function bearerToken(request: Request): string | null {
  const header = request.headers.get("Authorization") ?? "";
  return /^Bearer ([A-Za-z0-9._~+/=-]+)$/.exec(header)?.[1] ?? null;
}

/** One IPv4 address, or the /64 of an IPv6 address, which is what one connection usually gets. */
export function networkOf(address: string | null): string {
  if (!address) return "unknown";
  if (!address.includes(":")) return address;
  const [left = "", right] = address.toLowerCase().split("::");
  const start = left === "" ? [] : left.split(":");
  const end = right ? right.split(":") : [];
  const gap = right === undefined ? 0 : Math.max(0, 8 - start.length - end.length);
  return [...start, ...Array<string>(gap).fill("0"), ...end]
    .slice(0, 4)
    .map((part) => part.replace(/^0+(?=.)/, ""))
    .join(":");
}
