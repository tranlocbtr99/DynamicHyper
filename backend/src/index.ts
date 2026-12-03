import { ADMIN_HTML } from "./adminHtml";
import {
  generateLicenseKey,
  generateOrderCode,
  SignedLicensePayload,
  signLicensePayload,
  timingSafeEqual,
} from "./crypto";

export interface Env {
  DB: D1Database;
  ED25519_PRIVATE_KEY: string;
  SEPAY_WEBHOOK_API_KEY: string;
  ADMIN_API_KEY: string;
  BANK_CODE: string;
  BANK_ACCOUNT: string;
  BANK_OWNER: string;
  TRIAL_DAYS: string;
  MAX_DEVICES: string;
  PRICE_MONTHLY: string;
  PRICE_QUARTERLY: string;
  PRICE_YEARLY: string;
  PRICE_LIFETIME: string;
}

type PlanCode = "MONTHLY" | "QUARTERLY" | "YEARLY" | "LIFETIME";

interface PlanConfig {
  code: PlanCode;
  name: string;
  subtitle: string;
  priceVnd: number;
  durationDays: number | null; // null = lifetime
  badge: string | null;
}

const DAY_MS = 24 * 60 * 60 * 1000;
const DEVICE_HASH_RE = /^[0-9a-f]{64}$/i;

function isValidDeviceHash(hash: string): boolean {
  return DEVICE_HASH_RE.test(hash);
}

function normalizeLicenseKey(raw: string): string {
  return (raw || "")
    .replace(/[\u200B-\u200D\uFEFF\s]+/g, "")
    .replace(/[–—_]/g, "-")
    .toUpperCase();
}

function getPlans(env: Env): PlanConfig[] {
  return [
    {
      code: "MONTHLY",
      name: "Gói 1 Tháng",
      subtitle: "30 ngày mở khóa toàn bộ PRO",
      priceVnd: Number(env.PRICE_MONTHLY || "5000"),
      durationDays: 30,
      badge: null,
    },
    {
      code: "QUARTERLY",
      name: "Gói 3 Tháng",
      subtitle: "90 ngày mở khóa toàn bộ PRO",
      priceVnd: Number(env.PRICE_QUARTERLY || "19000"),
      durationDays: 90,
      badge: null,
    },
    {
      code: "YEARLY",
      name: "Gói 1 Năm",
      subtitle: "365 ngày · Chỉ ~3.200đ/tháng",
      priceVnd: Number(env.PRICE_YEARLY || "39000"),
      durationDays: 365,
      badge: "Tiết kiệm",
    },
    {
      code: "LIFETIME",
      name: "Gói Trọn Đời",
      subtitle: "Thanh toán 1 lần · Dùng vĩnh viễn",
      priceVnd: Number(env.PRICE_LIFETIME || "69000"),
      durationDays: null,
      badge: "Phổ biến nhất",
    },
  ];
}

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Headers": "Content-Type, X-Admin-Key, Authorization",
      "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    },
  });
}

function checkAdminAuth(request: Request, env: Env): boolean {
  const key = request.headers.get("X-Admin-Key") || "";
  if (!env.ADMIN_API_KEY || !key) return false;
  return timingSafeEqual(key, env.ADMIN_API_KEY);
}

function buildVietQrUrl(
  env: Env,
  amountVnd: number,
  orderCode: string
): string {
  const bankCode = env.BANK_CODE || "MB";
  const account = env.BANK_ACCOUNT || "079079189999";
  const info = encodeURIComponent(orderCode);
  return `https://qr.sepay.vn/img?acc=${account}&bank=${bankCode}&amount=${amountVnd}&des=${info}&template=compact`;
}

async function issueSignedToken(
  env: Env,
  plan: SignedLicensePayload["plan"],
  deviceHash: string,
  licenseKey: string | null,
  expiresAt: number
): Promise<string> {
  const payload: SignedLicensePayload = {
    v: 1,
    plan,
    deviceHash,
    licenseKey,
    issuedAt: Date.now(),
    expiresAt,
  };
  return signLicensePayload(payload, env.ED25519_PRIVATE_KEY);
}

async function upsertDeviceSeen(db: D1Database, deviceHash: string, now: number) {
  await db
    .prepare(
      `INSERT INTO devices (device_hash, first_seen_at, last_seen_at)
       VALUES (?, ?, ?)
       ON CONFLICT(device_hash) DO UPDATE SET last_seen_at = excluded.last_seen_at`
    )
    .bind(deviceHash, now, now)
    .run();
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    if (request.method === "OPTIONS") {
      return json({ ok: true });
    }

    const url = new URL(request.url);
    const path = url.pathname;

    try {
      // 0. Health & Admin UI
      if (request.method === "GET" && path === "/health") {
        return json({ ok: true, service: "dynamichyper-api", now: Date.now() });
      }
      if (request.method === "GET" && (path === "/admin" || path === "/admin/")) {
        return new Response(ADMIN_HTML, {
          headers: { "Content-Type": "text/html; charset=utf-8" },
        });
      }

      // 1. GET /v1/plans
      if (request.method === "GET" && path === "/v1/plans") {
        return json({
          trialDays: Number(env.TRIAL_DAYS || "3"),
          maxDevices: Number(env.MAX_DEVICES || "1"),
          bankCode: env.BANK_CODE || "MB",
          bankAccount: env.BANK_ACCOUNT || "079079189999",
          bankOwner: env.BANK_OWNER || "TRAN MINH LOC",
          plans: getPlans(env),
        });
      }

      // 2. POST /v1/trial/start
      if (request.method === "POST" && path === "/v1/trial/start") {
        const body = (await request.json().catch(() => ({}))) as {
          deviceHash?: string;
        };
        const deviceHash = (body.deviceHash || "").trim().toLowerCase();
        if (!isValidDeviceHash(deviceHash)) {
          return json({ error: "deviceHash không hợp lệ" }, 400);
        }

        const now = Date.now();
        const existing = await env.DB.prepare(
          "SELECT trial_started_at, trial_expires_at FROM devices WHERE device_hash = ?"
        )
          .bind(deviceHash)
          .first<{ trial_started_at: number | null; trial_expires_at: number | null }>();

        if (existing?.trial_started_at) {
          if (existing.trial_expires_at && existing.trial_expires_at > now) {
            const token = await issueSignedToken(
              env,
              "TRIAL",
              deviceHash,
              null,
              existing.trial_expires_at
            );
            return json({
              ok: true,
              alreadyStarted: true,
              expiresAt: existing.trial_expires_at,
              signedToken: token,
            });
          }
          return json(
            { error: "Thiết bị này đã sử dụng gói dùng thử 3 ngày trước đó." },
            409
          );
        }

        const trialDays = Number(env.TRIAL_DAYS || "3");
        const trialExpiresAt = now + trialDays * DAY_MS;
        await env.DB.prepare(
          `INSERT INTO devices (device_hash, trial_started_at, trial_expires_at, first_seen_at, last_seen_at)
           VALUES (?, ?, ?, ?, ?)
           ON CONFLICT(device_hash) DO UPDATE SET
             trial_started_at = excluded.trial_started_at,
             trial_expires_at = excluded.trial_expires_at,
             last_seen_at = excluded.last_seen_at`
        )
          .bind(deviceHash, now, trialExpiresAt, now, now)
          .run();

        const token = await issueSignedToken(
          env,
          "TRIAL",
          deviceHash,
          null,
          trialExpiresAt
        );
        return json({ ok: true, expiresAt: trialExpiresAt, signedToken: token });
      }

      // 3. POST /v1/orders/create
      if (request.method === "POST" && path === "/v1/orders/create") {
        const body = (await request.json().catch(() => ({}))) as {
          deviceHash?: string;
          planType?: string;
        };
        const deviceHash = (body.deviceHash || "").trim().toLowerCase();
        const plan = getPlans(env).find((p) => p.code === body.planType);
        if (!isValidDeviceHash(deviceHash) || !plan) {
          return json({ error: "Thông tin đơn hàng không hợp lệ" }, 400);
        }

        const now = Date.now();
        await upsertDeviceSeen(env.DB, deviceHash, now);

        let orderCode = generateOrderCode();
        for (let i = 0; i < 5; i++) {
          const dup = await env.DB.prepare(
            "SELECT 1 FROM orders WHERE order_code = ?"
          )
            .bind(orderCode)
            .first();
          if (!dup) break;
          orderCode = generateOrderCode();
        }

        const expiresAt = now + 15 * 60 * 1000; // 15 phút
        await env.DB.prepare(
          `INSERT INTO orders (order_code, device_hash, plan_type, amount_vnd, status, created_at, expires_at)
           VALUES (?, ?, ?, ?, 'PENDING', ?, ?)`
        )
          .bind(orderCode, deviceHash, plan.code, plan.priceVnd, now, expiresAt)
          .run();

        return json({
          ok: true,
          orderCode,
          planType: plan.code,
          amountVnd: plan.priceVnd,
          bankCode: env.BANK_CODE || "MB",
          bankAccount: env.BANK_ACCOUNT || "079079189999",
          bankOwner: env.BANK_OWNER || "TRAN MINH LOC",
          transferContent: orderCode,
          qrUrl: buildVietQrUrl(env, plan.priceVnd, orderCode),
          expiresAt,
        });
      }

      // 4. GET /v1/orders/:code/status
      const statusMatch = path.match(/^\/v1\/orders\/([A-Za-z0-9]+)\/status$/);
      if (request.method === "GET" && statusMatch) {
        const orderCode = statusMatch[1].toUpperCase();
        const reqDeviceHash = (url.searchParams.get("deviceHash") || "").trim();
        const order = await env.DB.prepare(
          "SELECT * FROM orders WHERE order_code = ?"
        )
          .bind(orderCode)
          .first<{
            order_code: string;
            device_hash: string;
            plan_type: PlanCode;
            amount_vnd: number;
            status: string;
            license_key: string | null;
            expires_at: number;
          }>();

        if (!order) return json({ error: "Không tìm thấy đơn hàng" }, 404);
        if (reqDeviceHash && !timingSafeEqual(reqDeviceHash, order.device_hash)) {
          return json({ error: "Không có quyền truy cập đơn hàng này" }, 403);
        }

        const now = Date.now();
        if (order.status === "PENDING" && now > order.expires_at) {
          await env.DB.prepare(
            "UPDATE orders SET status = 'EXPIRED' WHERE order_code = ?"
          )
            .bind(orderCode)
            .run();
          return json({ status: "EXPIRED", orderCode });
        }

        if (order.status === "PAID" && order.license_key) {
          if (!reqDeviceHash) {
            return json({ error: "Thiếu deviceHash xác thực đơn hàng" }, 403);
          }
          const lic = await env.DB.prepare(
            "SELECT * FROM licenses WHERE license_key = ?"
          )
            .bind(order.license_key)
            .first<{
              license_key: string;
              plan_type: PlanCode;
              expires_at: number | null;
            }>();
          const exp = lic?.expires_at ?? 0;
          const token = await issueSignedToken(
            env,
            (lic?.plan_type || order.plan_type) as SignedLicensePayload["plan"],
            order.device_hash,
            order.license_key,
            exp
          );
          return json({
            status: "PAID",
            orderCode,
            planType: lic?.plan_type || order.plan_type,
            licenseKey: order.license_key,
            expiresAt: exp,
            signedToken: token,
          });
        }

        return json({ status: order.status, orderCode });
      }

      // 5. POST /v1/webhook/sepay
      if (request.method === "POST" && path === "/v1/webhook/sepay") {
        const authHeader = request.headers.get("Authorization") || "";
        const expected = `Apikey ${env.SEPAY_WEBHOOK_API_KEY}`;
        if (!env.SEPAY_WEBHOOK_API_KEY || !timingSafeEqual(authHeader, expected)) {
          return json({ error: "Unauthorized webhook" }, 401);
        }

        const payload = (await request.json().catch(() => ({}))) as {
          id?: number | string;
          transferType?: string;
          transferAmount?: number;
          accountNumber?: string;
          content?: string;
          description?: string;
          referenceCode?: string;
        };

        if (payload.transferType && payload.transferType !== "in") {
          return json({ success: true, ignored: "outgoing" });
        }

        // Chỉ chấp nhận giao dịch vào đúng số tài khoản ngân hàng nhận thanh toán PRO
        const expectedAcc = (env.BANK_ACCOUNT || "079079189999").trim();
        const receivedAcc = (payload.accountNumber || "").trim();
        if (receivedAcc && expectedAcc && receivedAcc !== expectedAcc) {
          return json({ success: true, ignored: "wrong_account" });
        }

        const rawText = `${payload.content || ""} ${payload.description || ""}`;
        // Hỗ trợ cả trường hợp ngân hàng MB nối liền chữ không có khoảng trắng (VD: MBVCB.DH123456 hoặc DH123456FT)
        const match = rawText.toUpperCase().match(/DH\d{6}/);
        if (!match) {
          return json({ success: true, ignored: "no_order_code" });
        }

        const orderCode = match[0];
        const amount = Number(payload.transferAmount || 0);
        const now = Date.now();
        const txId = String(payload.referenceCode || payload.id || orderCode).trim();

        // Chống tái sử dụng 1 mã giao dịch ngân hàng để thanh toán nhiều đơn khác nhau
        if (txId && txId !== orderCode) {
          const dupTx = await env.DB.prepare(
            "SELECT order_code FROM orders WHERE gateway_tx_id = ?"
          )
            .bind(txId)
            .first<{ order_code: string }>();
          if (dupTx) {
            return json({ success: true, ignored: "duplicate_gateway_tx" });
          }
        }

        const order = await env.DB.prepare(
          "SELECT * FROM orders WHERE order_code = ?"
        )
          .bind(orderCode)
          .first<{
            order_code: string;
            device_hash: string;
            plan_type: PlanCode;
            amount_vnd: number;
            status: string;
            created_at: number;
          }>();

        // Cho phép chốt cả đơn EXPIRED trong vòng 24 giờ để khách chuyển trễ vài giây sau phút 15 không bị mất tiền oan
        const canAcceptStatus =
          order?.status === "PENDING" ||
          (order?.status === "EXPIRED" && now - order.created_at <= DAY_MS);
        if (!order || !canAcceptStatus) {
          return json({ success: true, ignored: "already_processed_or_missing" });
        }
        if (amount < order.amount_vnd) {
          return json({ success: true, ignored: "insufficient_amount" });
        }

        // Khóa nguyên tử (atomic claim) chống SePay gửi 2 webhook song song sinh 2 key
        const claim = await env.DB.prepare(
          `UPDATE orders SET status = 'PAID', gateway_tx_id = ?, paid_at = ?
           WHERE order_code = ? AND status IN ('PENDING', 'EXPIRED')`
        )
          .bind(txId, now, orderCode)
          .run();
        if (!claim.meta?.changes || claim.meta.changes < 1) {
          return json({ success: true, ignored: "concurrent_already_claimed" });
        }

        const plan = getPlans(env).find((p) => p.code === order.plan_type);
        const durationDays = plan?.durationDays ?? null;
        // Cộng dồn thời hạn nếu thiết bị đã có gói có thời hạn còn hiệu lực
        let baseStart = now;
        if (durationDays !== null) {
          const curActive = await env.DB.prepare(
            `SELECT MAX(l.expires_at) AS max_exp
             FROM license_activations a
             JOIN licenses l ON l.license_key = a.license_key
             WHERE a.device_hash = ? AND l.status = 'ACTIVE' AND l.expires_at IS NOT NULL AND l.expires_at > ?`
          )
            .bind(order.device_hash, now)
            .first<{ max_exp: number | null }>();
          if (curActive?.max_exp && curActive.max_exp > now) {
            baseStart = curActive.max_exp;
          }
        }
        const expiresAt = durationDays ? baseStart + durationDays * DAY_MS : null;
        const maxDevices = Number(env.MAX_DEVICES || "1");
        const licenseKey = generateLicenseKey();

        await env.DB.batch([
          env.DB.prepare(
            `INSERT INTO licenses (license_key, plan_type, status, max_devices, duration_days, expires_at, note, created_at)
             VALUES (?, ?, 'ACTIVE', ?, ?, ?, ?, ?)`
          ).bind(
            licenseKey,
            order.plan_type,
            maxDevices,
            durationDays,
            expiresAt,
            `SePay ${orderCode}`,
            now
          ),
          env.DB.prepare(
            `INSERT OR IGNORE INTO license_activations (license_key, device_hash, activated_at)
             VALUES (?, ?, ?)`
          ).bind(licenseKey, order.device_hash, now),
          env.DB.prepare(
            `UPDATE orders SET license_key = ? WHERE order_code = ?`
          ).bind(licenseKey, orderCode),
        ]);

        return json({ success: true, orderCode, licenseKey });
      }

      // 6. POST /v1/license/activate
      if (request.method === "POST" && path === "/v1/license/activate") {
        const body = (await request.json().catch(() => ({}))) as {
          licenseKey?: string;
          deviceHash?: string;
        };
        const licenseKey = normalizeLicenseKey(body.licenseKey || "");
        const deviceHash = (body.deviceHash || "").trim().toLowerCase();
        if (!licenseKey || !isValidDeviceHash(deviceHash)) {
          return json({ error: "Thiếu mã kích hoạt hoặc deviceHash" }, 400);
        }

        const lic = await env.DB.prepare(
          "SELECT * FROM licenses WHERE license_key = ?"
        )
          .bind(licenseKey)
          .first<{
            license_key: string;
            plan_type: PlanCode;
            status: string;
            max_devices: number;
            duration_days: number | null;
            expires_at: number | null;
          }>();

        if (!lic) return json({ error: "Mã kích hoạt không tồn tại." }, 404);
        if (lic.status !== "ACTIVE") {
          return json({ error: "Mã kích hoạt này đã bị thu hồi." }, 403);
        }

        const now = Date.now();
        await upsertDeviceSeen(env.DB, deviceHash, now);

        const acts = await env.DB.prepare(
          "SELECT device_hash FROM license_activations WHERE license_key = ?"
        )
          .bind(licenseKey)
          .all<{ device_hash: string }>();

        const boundDevices = (acts.results || []).map((r) => r.device_hash);
        const alreadyBound = boundDevices.includes(deviceHash);
        if (!alreadyBound && boundDevices.length >= lic.max_devices) {
          return json(
            {
              error: `Mã này đã kích hoạt tối đa ${lic.max_devices} thiết bị. Liên hệ tác giả để gỡ máy cũ.`,
            },
            409
          );
        }

        let expiresAt = lic.expires_at;
        if (expiresAt === null && lic.duration_days !== null) {
          expiresAt = now + lic.duration_days * DAY_MS;
          await env.DB.prepare(
            "UPDATE licenses SET expires_at = ? WHERE license_key = ?"
          )
            .bind(expiresAt, licenseKey)
            .run();
        }

        if (expiresAt !== null && expiresAt <= now) {
          return json({ error: "Mã kích hoạt đã hết hạn sử dụng." }, 410);
        }

        if (!alreadyBound) {
          await env.DB.prepare(
            "INSERT OR IGNORE INTO license_activations (license_key, device_hash, activated_at) VALUES (?, ?, ?)"
          )
            .bind(licenseKey, deviceHash, now)
            .run();

          // Hậu kiểm nguyên tử chống race-condition 2 máy kích hoạt cùng 1 key tại cùng 1 thời điểm
          const verifyActs = await env.DB.prepare(
            "SELECT device_hash FROM license_activations WHERE license_key = ? ORDER BY activated_at ASC, rowid ASC"
          )
            .bind(licenseKey)
            .all<{ device_hash: string }>();
          const ordered = (verifyActs.results || []).map((r) => r.device_hash);
          const allowedSlice = ordered.slice(0, lic.max_devices);
          if (!allowedSlice.includes(deviceHash)) {
            await env.DB.prepare(
              "DELETE FROM license_activations WHERE license_key = ? AND device_hash = ?"
            )
              .bind(licenseKey, deviceHash)
              .run();
            return json(
              {
                error: `Mã này đã kích hoạt tối đa ${lic.max_devices} thiết bị. Liên hệ tác giả để gỡ máy cũ.`,
              },
              409
            );
          }
        }

        const token = await issueSignedToken(
          env,
          lic.plan_type,
          deviceHash,
          licenseKey,
          expiresAt ?? 0
        );
        return json({
          ok: true,
          planType: lic.plan_type,
          licenseKey,
          expiresAt: expiresAt ?? 0,
          signedToken: token,
        });
      }

      // 7. POST /v1/license/refresh
      if (request.method === "POST" && path === "/v1/license/refresh") {
        const body = (await request.json().catch(() => ({}))) as {
          deviceHash?: string;
        };
        const deviceHash = (body.deviceHash || "").trim().toLowerCase();
        if (!isValidDeviceHash(deviceHash)) return json({ error: "Invalid deviceHash" }, 400);

        const now = Date.now();
        await upsertDeviceSeen(env.DB, deviceHash, now);

        // Ưu tiên license trả phí còn hạn (hoặc LIFETIME)
        const activeLic = await env.DB.prepare(
          `SELECT l.license_key, l.plan_type, l.expires_at
           FROM license_activations a
           JOIN licenses l ON l.license_key = a.license_key
           WHERE a.device_hash = ? AND l.status = 'ACTIVE'
             AND (l.expires_at IS NULL OR l.expires_at > ?)
           ORDER BY CASE WHEN l.expires_at IS NULL THEN 1 ELSE 0 END DESC, l.expires_at DESC
           LIMIT 1`
        )
          .bind(deviceHash, now)
          .first<{
            license_key: string;
            plan_type: PlanCode;
            expires_at: number | null;
          }>();

        if (activeLic) {
          const exp = activeLic.expires_at ?? 0;
          const token = await issueSignedToken(
            env,
            activeLic.plan_type,
            deviceHash,
            activeLic.license_key,
            exp
          );
          return json({
            ok: true,
            planType: activeLic.plan_type,
            licenseKey: activeLic.license_key,
            expiresAt: exp,
            signedToken: token,
          });
        }

        // Kiểm tra trial còn hạn
        const dev = await env.DB.prepare(
          "SELECT trial_expires_at FROM devices WHERE device_hash = ?"
        )
          .bind(deviceHash)
          .first<{ trial_expires_at: number | null }>();

        if (dev?.trial_expires_at && dev.trial_expires_at > now) {
          const token = await issueSignedToken(
            env,
            "TRIAL",
            deviceHash,
            null,
            dev.trial_expires_at
          );
          return json({
            ok: true,
            planType: "TRIAL",
            expiresAt: dev.trial_expires_at,
            signedToken: token,
          });
        }

        return json({ ok: true, planType: "FREE", signedToken: null });
      }

      // 8. ADMIN ENDPOINTS
      if (path.startsWith("/v1/admin/")) {
        if (!checkAdminAuth(request, env)) {
          return json({ error: "Unauthorized" }, 401);
        }

        if (request.method === "GET" && path === "/v1/admin/keys") {
          const rows = await env.DB.prepare(
            `SELECT l.license_key, l.plan_type, l.status, l.max_devices, l.duration_days, l.expires_at, l.note, l.created_at,
                    (SELECT COUNT(*) FROM license_activations a WHERE a.license_key = l.license_key) AS active_devices
             FROM licenses l
             ORDER BY l.created_at DESC
             LIMIT 100`
          ).all();
          return json({ ok: true, keys: rows.results || [] });
        }

        if (request.method === "POST" && path === "/v1/admin/keys/generate") {
          const body = (await request.json().catch(() => ({}))) as {
            planType?: PlanCode;
            durationDays?: number;
            maxDevices?: number;
            note?: string;
          };
          const planType = (body.planType || "LIFETIME") as PlanCode;
          const plan = getPlans(env).find((p) => p.code === planType);
          if (!plan) {
            return json({ error: "Gói không hợp lệ (MONTHLY|QUARTERLY|YEARLY|LIFETIME)" }, 400);
          }
          const durationDays =
            planType === "LIFETIME"
              ? null
              : body.durationDays ?? plan?.durationDays ?? 30;
          const maxDevices = Math.max(1, Number(body.maxDevices || env.MAX_DEVICES || "1"));
          const licenseKey = generateLicenseKey();
          const now = Date.now();

          await env.DB.prepare(
            `INSERT INTO licenses (license_key, plan_type, status, max_devices, duration_days, expires_at, note, created_at)
             VALUES (?, ?, 'ACTIVE', ?, ?, NULL, ?, ?)`
          )
            .bind(
              licenseKey,
              planType,
              maxDevices,
              durationDays,
              (body.note || "").slice(0, 120),
              now
            )
            .run();

          return json({ ok: true, licenseKey, planType, durationDays, maxDevices });
        }

        if (request.method === "POST" && path === "/v1/admin/keys/unbind") {
          const body = (await request.json().catch(() => ({}))) as {
            licenseKey?: string;
          };
          const licenseKey = (body.licenseKey || "").trim().toUpperCase();
          await env.DB.prepare(
            "DELETE FROM license_activations WHERE license_key = ?"
          )
            .bind(licenseKey)
            .run();
          return json({ ok: true, licenseKey });
        }

        if (request.method === "POST" && path === "/v1/admin/keys/revoke") {
          const body = (await request.json().catch(() => ({}))) as {
            licenseKey?: string;
          };
          const licenseKey = (body.licenseKey || "").trim().toUpperCase();
          await env.DB.prepare(
            "UPDATE licenses SET status = 'REVOKED' WHERE license_key = ?"
          )
            .bind(licenseKey)
            .run();
          return json({ ok: true, licenseKey });
        }
      }

      return json({ error: "Not found" }, 404);
    } catch (err) {
      return json(
        { error: err instanceof Error ? err.message : "Internal error" },
        500
      );
    }
  },
};
