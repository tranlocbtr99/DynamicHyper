import crypto from "node:crypto";

const { privateKey, publicKey } = crypto.generateKeyPairSync("ed25519");
const privatePkcs8Base64 = privateKey
  .export({ type: "pkcs8", format: "der" })
  .toString("base64");
const publicSpkiBase64 = publicKey
  .export({ type: "spki", format: "der" })
  .toString("base64");

const adminApiKey = "dh_admin_" + crypto.randomBytes(18).toString("hex");
const sepayApiKey = "dh_sepay_" + crypto.randomBytes(18).toString("hex");

console.log(
  JSON.stringify(
    {
      ED25519_PRIVATE_KEY: privatePkcs8Base64,
      ED25519_PUBLIC_KEY: publicSpkiBase64,
      ADMIN_API_KEY: adminApiKey,
      SEPAY_WEBHOOK_API_KEY: sepayApiKey,
    },
    null,
    2
  )
);
