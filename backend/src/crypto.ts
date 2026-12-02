export interface SignedLicensePayload {
  v: number;
  plan: "TRIAL" | "MONTHLY" | "QUARTERLY" | "YEARLY" | "LIFETIME";
  deviceHash: string;
  licenseKey: string | null;
  issuedAt: number; // ms epoch
  expiresAt: number; // ms epoch (0 = lifetime)
}

function bytesToBase64Url(bytes: Uint8Array): string {
  let binary = "";
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]);
  }
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

function base64ToBytes(b64: string): Uint8Array {
  const normalized = b64.replace(/-/g, "+").replace(/_/g, "/");
  const binary = atob(normalized);
  const out = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) {
    out[i] = binary.charCodeAt(i);
  }
  return out;
}

export async function signLicensePayload(
  payload: SignedLicensePayload,
  privateKeyPkcs8Base64: string
): Promise<string> {
  const pkcs8 = base64ToBytes(privateKeyPkcs8Base64.trim());
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pkcs8,
    { name: "Ed25519" },
    false,
    ["sign"]
  );
  const payloadJson = JSON.stringify(payload);
  const payloadBytes = new TextEncoder().encode(payloadJson);
  const payloadB64 = bytesToBase64Url(payloadBytes);

  // Sign the exact base64url payload string (UTF-8 bytes) so verifier never depends on JSON key re-serialization
  const sigBuf = await crypto.subtle.sign(
    { name: "Ed25519" },
    key,
    new TextEncoder().encode(payloadB64)
  );
  const sigB64 = bytesToBase64Url(new Uint8Array(sigBuf));
  return `${payloadB64}.${sigB64}`;
}

export function generateLicenseKey(): string {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const randBytes = new Uint8Array(12);
  crypto.getRandomValues(randBytes);
  const chars: string[] = [];
  for (let i = 0; i < 12; i++) {
    chars.push(alphabet[randBytes[i] % alphabet.length]);
  }
  return `DH-${chars.slice(0, 4).join("")}-${chars.slice(4, 8).join("")}-${chars.slice(8, 12).join("")}`;
}

export function generateOrderCode(): string {
  const randBytes = new Uint8Array(4);
  crypto.getRandomValues(randBytes);
  const num =
    ((randBytes[0] << 24) |
      (randBytes[1] << 16) |
      (randBytes[2] << 8) |
      randBytes[3]) >>>
    0;
  const sixDigits = String(100000 + (num % 900000));
  return `DH${sixDigits}`;
}

export function timingSafeEqual(a: string, b: string): boolean {
  const aBytes = new TextEncoder().encode(a);
  const bBytes = new TextEncoder().encode(b);
  if (aBytes.length !== bBytes.length) return false;
  let diff = 0;
  for (let i = 0; i < aBytes.length; i++) {
    diff |= aBytes[i] ^ bBytes[i];
  }
  return diff === 0;
}
