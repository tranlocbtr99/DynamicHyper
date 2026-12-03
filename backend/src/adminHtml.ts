export const ADMIN_HTML = `<!DOCTYPE html>
<html lang="vi">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1" />
<title>DynamicHyper PRO · Quản Trị Key</title>
<style>
  :root {
    --bg: #050b16; --card: rgba(15, 27, 48, 0.78); --border: rgba(255,255,255,0.12);
    --cyan: #00d2ff; --blue: #0a84ff; --green: #30d158; --red: #ff453a; --text: #f2f6ff; --muted: #93a4c3;
  }
  * { box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; }
  body { margin: 0; background: radial-gradient(circle at top right, #0e2a54, var(--bg) 55%); color: var(--text); min-height: 100vh; padding: 18px; }
  .wrap { max-width: 820px; margin: 0 auto; }
  h1 { font-size: 22px; margin: 0 0 4px; }
  .sub { color: var(--muted); font-size: 13px; margin-bottom: 18px; }
  .card { background: var(--card); border: 1px solid var(--border); border-radius: 20px; padding: 16px; margin-bottom: 16px; backdrop-filter: blur(18px); }
  .row { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; }
  input, select { background: rgba(0,0,0,0.35); border: 1px solid var(--border); color: var(--text); padding: 10px 12px; border-radius: 12px; font-size: 14px; outline: none; }
  input:focus, select:focus { border-color: var(--cyan); }
  button { background: linear-gradient(135deg, var(--blue), var(--cyan)); border: none; color: #fff; font-weight: 600; padding: 10px 16px; border-radius: 12px; cursor: pointer; font-size: 14px; }
  button.sec { background: rgba(255,255,255,0.1); }
  button.danger { background: rgba(255,69,58,0.22); color: #ff8a80; border: 1px solid rgba(255,69,58,0.4); padding: 6px 10px; font-size: 12px; }
  button.warn { background: rgba(255,159,10,0.2); color: #ffd180; border: 1px solid rgba(255,159,10,0.4); padding: 6px 10px; font-size: 12px; }
  .key-box { margin-top: 12px; padding: 14px; border-radius: 14px; background: rgba(48,209,88,0.14); border: 1px solid rgba(48,209,88,0.45); display: none; justify-content: space-between; align-items: center; gap: 10px; }
  .key-code { font-family: ui-monospace, monospace; font-size: 18px; font-weight: 700; color: #7dff9b; letter-spacing: 1px; }
  table { width: 100%; border-collapse: collapse; font-size: 13px; margin-top: 8px; }
  th, td { text-align: left; padding: 10px 6px; border-bottom: 1px solid rgba(255,255,255,0.07); }
  th { color: var(--muted); font-weight: 600; }
  .badge { display: inline-block; padding: 2px 8px; border-radius: 999px; font-size: 11px; font-weight: 700; }
  .b-active { background: rgba(48,209,88,0.2); color: var(--green); }
  .b-revoked { background: rgba(255,69,58,0.2); color: var(--red); }
  .mono { font-family: ui-monospace, monospace; font-size: 12.5px; }
  .hidden { display: none; }
</style>
</head>
<body>
<div class="wrap">
  <h1>DynamicHyper PRO · Quản Trị Key</h1>
  <div class="sub">Tạo License Key 1 chạm (1 máy/key), gỡ ràng buộc khi khách đổi máy hoặc thu hồi key.</div>

  <div id="authCard" class="card">
    <div class="row">
      <input id="adminKeyInput" type="password" placeholder="Nhập ADMIN_API_KEY..." style="flex:1;min-width:220px" />
      <button onclick="login()">Đăng nhập</button>
    </div>
  </div>

  <div id="panel" class="hidden">
    <div class="card">
      <h3 style="margin:0 0 12px;font-size:15px">Cấp License Key mới</h3>
      <div class="row">
        <select id="planSelect">
          <option value="MONTHLY">1 Tháng (30 ngày · 5k)</option>
          <option value="QUARTERLY">3 Tháng (90 ngày · 19k)</option>
          <option value="YEARLY">1 Năm (365 ngày · 39k)</option>
          <option value="LIFETIME" selected>Trọn đời (Vĩnh viễn · 69k)</option>
        </select>
        <input id="noteInput" placeholder="Ghi chú (VD: Tặng bạn Nam)" style="flex:1;min-width:180px" />
        <button onclick="generateKey()">+ Tạo Key</button>
      </div>
      <div id="newKeyBox" class="key-box">
        <div>
          <div style="font-size:11px;color:#b8f5c6">KEY MỚI ĐÃ TẠO (1 MÁY)</div>
          <div id="newKeyText" class="key-code"></div>
        </div>
        <button class="sec" onclick="copyNewKey()">Sao chép</button>
      </div>
    </div>

    <div class="card">
      <div class="row" style="justify-content:space-between;margin-bottom:6px">
        <h3 style="margin:0;font-size:15px">Danh sách Key gần đây</h3>
        <button class="sec" onclick="loadKeys()">Làm mới</button>
      </div>
      <div style="overflow-x:auto">
        <table>
          <thead><tr><th>License Key</th><th>Gói</th><th>Máy</th><th>Ghi chú</th><th>Trạng thái</th><th>Thao tác</th></tr></thead>
          <tbody id="keysBody"></tbody>
        </table>
      </div>
    </div>
  </div>
</div>
<script>
  let KEY = sessionStorage.getItem('dh_admin_key') || '';
  if (KEY) { document.getElementById('adminKeyInput').value = KEY; login(); }

  async function api(path, method = 'GET', body = null) {
    const res = await fetch(path, {
      method,
      headers: { 'Content-Type': 'application/json', 'X-Admin-Key': KEY },
      body: body ? JSON.stringify(body) : null
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || ('HTTP ' + res.status));
    return data;
  }

  async function login() {
    KEY = document.getElementById('adminKeyInput').value.trim();
    if (!KEY) return;
    try {
      await loadKeys();
      sessionStorage.setItem('dh_admin_key', KEY);
      document.getElementById('authCard').classList.add('hidden');
      document.getElementById('panel').classList.remove('hidden');
    } catch (e) {
      alert('Sai ADMIN_API_KEY: ' + e.message);
    }
  }

  async function generateKey() {
    try {
      const planType = document.getElementById('planSelect').value;
      const note = document.getElementById('noteInput').value.trim();
      const data = await api('/v1/admin/keys/generate', 'POST', { planType, note, maxDevices: 1 });
      document.getElementById('newKeyText').textContent = data.licenseKey;
      document.getElementById('newKeyBox').style.display = 'flex';
      document.getElementById('noteInput').value = '';
      loadKeys();
    } catch (e) { alert('Lỗi tạo key: ' + e.message); }
  }

  function copyNewKey() {
    const code = document.getElementById('newKeyText').textContent;
    navigator.clipboard.writeText(code).then(() => alert('Đã sao chép: ' + code));
  }

  async function unbindKey(licenseKey) {
    if (!confirm('Gỡ thiết bị đã kích hoạt của key ' + licenseKey + ' để dùng trên máy mới?')) return;
    try { await api('/v1/admin/keys/unbind', 'POST', { licenseKey }); loadKeys(); }
    catch (e) { alert(e.message); }
  }

  async function revokeKey(licenseKey) {
    if (!confirm('Thu hồi vĩnh viễn key ' + licenseKey + '?')) return;
    try { await api('/v1/admin/keys/revoke', 'POST', { licenseKey }); loadKeys(); }
    catch (e) { alert(e.message); }
  }

  function esc(str) {
    return String(str ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  async function loadKeys() {
    const data = await api('/v1/admin/keys');
    const tb = document.getElementById('keysBody');
    tb.innerHTML = (data.keys || []).map(k => {
      const safeKey = esc(k.license_key);
      const safePlan = esc(k.plan_type);
      const safeNote = esc(k.note || '—');
      const safeStatus = esc(k.status);
      return \`
      <tr>
        <td class="mono">\${safeKey}</td>
        <td>\${safePlan}</td>
        <td>\${Number(k.active_devices) || 0}/\${Number(k.max_devices) || 1}</td>
        <td>\${safeNote}</td>
        <td><span class="badge \${k.status === 'ACTIVE' ? 'b-active' : 'b-revoked'}">\${safeStatus}</span></td>
        <td class="row" style="gap:6px">
          <button class="warn" onclick="unbindKey('\${safeKey}')">Gỡ máy</button>
          \${k.status === 'ACTIVE' ? \`<button class="danger" onclick="revokeKey('\${safeKey}')">Thu hồi</button>\` : ''}
        </td>
      </tr>\`;
    }).join('');
  }
</script>
</body>
</html>`;
