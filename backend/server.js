require("dotenv").config();
const express = require("express");
const helmet = require("helmet");
const rateLimit = require("express-rate-limit");
const crypto = require("crypto");
const Database = require("better-sqlite3");
const twilio = require("twilio");

const app = express();
app.use(helmet());
app.use(express.json({ limit: "32kb" }));
app.use("/api/", rateLimit({ windowMs: 60_000, limit: 60 }));

const db = new Database(process.env.DATABASE_FILE || "./himaya.sqlite");
db.pragma("journal_mode = WAL");
db.exec(`
CREATE TABLE IF NOT EXISTS pair_codes (
  code_hash TEXT PRIMARY KEY, expires_at INTEGER NOT NULL, used INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS devices (
  id TEXT PRIMARY KEY, token_hash TEXT NOT NULL UNIQUE, name TEXT NOT NULL,
  created_at INTEGER NOT NULL, last_seen INTEGER NOT NULL,
  protection_enabled INTEGER NOT NULL DEFAULT 0, last_alert_at INTEGER NOT NULL DEFAULT 0,
  last_dns_host TEXT DEFAULT '', last_dns_mode TEXT DEFAULT ''
);
CREATE TABLE IF NOT EXISTS events (
  id INTEGER PRIMARY KEY AUTOINCREMENT, device_id TEXT NOT NULL,
  kind TEXT NOT NULL, detail TEXT NOT NULL, created_at INTEGER NOT NULL
);
`);

const sha = s => crypto.createHash("sha256").update(s).digest("hex");
const now = () => Date.now();
const parentAuth = (req, res, next) => {
  const key = (req.headers.authorization || "").replace(/^Bearer /, "");
  if (!process.env.PARENT_ADMIN_KEY || !crypto.timingSafeEqual(
    Buffer.from(sha(key)), Buffer.from(sha(process.env.PARENT_ADMIN_KEY)))) {
    return res.status(401).json({ error: "unauthorized" });
  }
  next();
};
const deviceAuth = (req, res, next) => {
  const token = (req.headers.authorization || "").replace(/^Bearer /, "");
  if (!token) return res.status(401).json({ error: "missing device token" });
  const device = db.prepare("SELECT * FROM devices WHERE token_hash=?").get(sha(token));
  if (!device) return res.status(401).json({ error: "invalid device token" });
  req.device = device; next();
};

async function sendAlerts(message) {
  const { TWILIO_ACCOUNT_SID, TWILIO_AUTH_TOKEN, TWILIO_FROM_NUMBER, PARENT_ALERT_NUMBER } = process.env;
  if (!TWILIO_ACCOUNT_SID || !TWILIO_AUTH_TOKEN || !TWILIO_FROM_NUMBER || !PARENT_ALERT_NUMBER) {
    console.warn("SMS/Voice not configured; alert retained in events only:", message);
    return;
  }
  const client = twilio(TWILIO_ACCOUNT_SID, TWILIO_AUTH_TOKEN);
  await client.messages.create({ from: TWILIO_FROM_NUMBER, to: PARENT_ALERT_NUMBER, body: message });
  const xmlText = message.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
  await client.calls.create({
    from: TWILIO_FROM_NUMBER, to: PARENT_ALERT_NUMBER,
    twiml: `<Response><Say language="ar-EG">${xmlText}</Say></Response>`
  });
}

app.get("/health", (_, res) => res.json({ ok: true, service: "HIMAYA" }));

// Parent creates a one-time pairing code. Protect this endpoint with server admin key.
app.post("/api/parent/pair-code", parentAuth, (req, res) => {
  const code = String(crypto.randomInt(100000, 999999));
  db.prepare("INSERT INTO pair_codes(code_hash, expires_at, used) VALUES(?,?,0)")
    .run(sha(code), now() + 10 * 60_000);
  res.json({ pairCode: code, expiresInMinutes: 10 });
});

app.get("/api/parent/devices", parentAuth, (req, res) => {
  const rows = db.prepare("SELECT id,name,created_at,last_seen,protection_enabled,last_dns_host,last_dns_mode FROM devices ORDER BY created_at DESC").all();
  res.json({ devices: rows.map(d => ({ ...d, online: now() - d.last_seen < 45 * 60_000 })) });
});

app.get("/api/parent/events", parentAuth, (req, res) => {
  const rows = db.prepare("SELECT * FROM events ORDER BY created_at DESC LIMIT 200").all();
  res.json({ events: rows });
});

app.post("/api/device/pair", (req, res) => {
  const code = String(req.body.pairCode || "");
  const name = String(req.body.deviceName || "Android device").slice(0, 100);
  const record = db.prepare("SELECT * FROM pair_codes WHERE code_hash=? AND used=0 AND expires_at>?").get(sha(code), now());
  if (!record) return res.status(400).json({ error: "invalid_or_expired_pair_code" });
  const deviceId = crypto.randomUUID();
  const deviceToken = crypto.randomBytes(32).toString("hex");
  const tx = db.transaction(() => {
    db.prepare("UPDATE pair_codes SET used=1 WHERE code_hash=?").run(sha(code));
    db.prepare("INSERT INTO devices(id,token_hash,name,created_at,last_seen) VALUES(?,?,?,?,?)")
      .run(deviceId, sha(deviceToken), name, now(), now());
    db.prepare("INSERT INTO events(device_id,kind,detail,created_at) VALUES(?,?,?,?)")
      .run(deviceId, "paired", "تم ربط جهاز جديد", now());
  });
  tx();
  res.json({ deviceId, deviceToken });
});

app.post("/api/device/heartbeat", deviceAuth, async (req, res) => {
  const enabled = req.body.protectionEnabled === true ? 1 : 0;
  const host = String(req.body.dnsHost || "").slice(0, 200);
  const mode = String(req.body.dnsMode || "").slice(0, 40);
  const name = String(req.body.deviceName || req.device.name).slice(0, 100);
  db.prepare("UPDATE devices SET name=?,last_seen=?,protection_enabled=?,last_dns_host=?,last_dns_mode=? WHERE id=?")
    .run(name, now(), enabled, host, mode, req.device.id);

  const wasEnabled = req.device.protection_enabled === 1;
  if (enabled === 0 && wasEnabled) {
    db.prepare("INSERT INTO events(device_id,kind,detail,created_at) VALUES(?,?,?,?)")
      .run(req.device.id, "protection_disabled", "لم يعد إعداد DNS العائلي ظاهراً", now());
    try { await sendAlerts(`تنبيه HIMAYA: تم رصد توقف إعداد الحماية على الجهاز ${name}.`); } catch (e) { console.error("alert error", e.message); }
  }
  res.json({ ok: true, receivedAt: now() });
});

// Detect lost heartbeat. This detects loss of contact, not proof of uninstall.
const timeoutMs = Number(process.env.HEARTBEAT_TIMEOUT_MINUTES || 45) * 60_000;
const cooldownMs = Number(process.env.ALERT_COOLDOWN_MINUTES || 180) * 60_000;
setInterval(async () => {
  const cutoff = now() - timeoutMs;
  const stale = db.prepare("SELECT * FROM devices WHERE last_seen<? AND last_alert_at<?").all(cutoff, now() - cooldownMs);
  for (const d of stale) {
    db.prepare("UPDATE devices SET last_alert_at=? WHERE id=?").run(now(), d.id);
    db.prepare("INSERT INTO events(device_id,kind,detail,created_at) VALUES(?,?,?,?)")
      .run(d.id, "device_offline", "انقطع اتصال الجهاز بالخادم؛ لا يمكن الجزم بسبب الانقطاع", now());
    try { await sendAlerts(`تنبيه HIMAYA: انقطع اتصال جهاز الطفل ${d.name} منذ أكثر من ${process.env.HEARTBEAT_TIMEOUT_MINUTES || 45} دقيقة. قد يكون السبب الإنترنت أو إيقاف الجهاز أو إزالة التطبيق.`); }
    catch (e) { console.error("offline alert error", e.message); }
  }
}, 60_000);

const port = Number(process.env.PORT || 8080);
app.listen(port, () => console.log(`HIMAYA API listening on ${port}`));
