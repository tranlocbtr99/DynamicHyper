#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"
SECRETS_FILE="${1:-/home/loctm/.gemini/antigravity/brain/e68d7f6b-10ec-428b-8dfc-241fa672f6bc/scratch/billing_secrets.json}"

if [ ! -f "$SECRETS_FILE" ]; then
  echo "Khong tim thay file secrets: $SECRETS_FILE"
  echo "Chay: node scripts/keygen.mjs > secrets.json roi truyen duong dan vao ./deploy.sh secrets.json"
  exit 1
fi

echo "==> 1. Kiem tra dang nhap Cloudflare Wrangler..."
npx wrangler whoami || npx wrangler login

echo "==> 2. Tao hoac lay D1 database 'dynamic_hyper_db'..."
DB_ID=$(npx wrangler d1 list --json | node -e '
  const list = JSON.parse(require("fs").readFileSync(0, "utf8"));
  const found = list.find(d => d.name === "dynamic_hyper_db");
  if (found) console.log(found.uuid);
')

if [ -z "$DB_ID" ]; then
  DB_ID=$(npx wrangler d1 create dynamic_hyper_db --json | node -e '
    const d = JSON.parse(require("fs").readFileSync(0, "utf8"));
    console.log(d.uuid || d.database_id || "");
  ')
fi
echo "D1 database_id = $DB_ID"

node -e "
  const fs = require('fs');
  let txt = fs.readFileSync('wrangler.jsonc', 'utf8');
  txt = txt.replace(/\"database_id\":\s*\"[^\"]+\"/, '\"database_id\": \"$DB_ID\"');
  fs.writeFileSync('wrangler.jsonc', txt);
"

echo "==> 3. Chay migration D1 remote..."
npx wrangler d1 migrations apply dynamic_hyper_db --remote

echo "==> 4. Nap 3 Cloudflare Secrets (Ed25519, Admin, SePay)..."
node -e "console.log(require('$SECRETS_FILE').ED25519_PRIVATE_KEY)" | npx wrangler secret put ED25519_PRIVATE_KEY
node -e "console.log(require('$SECRETS_FILE').ADMIN_API_KEY)" | npx wrangler secret put ADMIN_API_KEY
node -e "console.log(require('$SECRETS_FILE').SEPAY_WEBHOOK_API_KEY)" | npx wrangler secret put SEPAY_WEBHOOK_API_KEY

echo "==> 5. Deploy Cloudflare Worker..."
npx wrangler deploy
echo "HOAN TAT! Xem URL Worker phia tren: /admin (Quan tri Key) & /v1/webhook/sepay (SePay Webhook)."
