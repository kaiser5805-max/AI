import express from "express";
import multiAiRouter from "./multi-ai.js";

const app = express();
app.set("trust proxy", 1);
app.use(express.json({ limit: "8kb" }));

const allowedOrigin = "https://appassets.androidplatform.net";
const requests = new Map();
const WINDOW_MS = 60_000;
const MAX_REQUESTS = 12;

app.use((req, res, next) => {
  const origin = req.headers.origin;
  if (origin && origin !== allowedOrigin) {
    return res.status(403).json({ error: "Origin not allowed" });
  }
  if (origin === allowedOrigin) {
    res.setHeader("Access-Control-Allow-Origin", allowedOrigin);
    res.setHeader("Vary", "Origin");
  }
  res.setHeader("Cache-Control", "no-store");
  if (req.method === "OPTIONS") {
    res.setHeader("Access-Control-Allow-Methods", "POST, GET, OPTIONS");
    res.setHeader("Access-Control-Allow-Headers", "Content-Type");
    return res.sendStatus(204);
  }
  next();
});

app.use("/ai", rateLimit, multiAiRouter);

function rateLimit(req, res, next) {
  const now = Date.now();
  const ip = req.ip || req.socket.remoteAddress || "unknown";
  const current = requests.get(ip);
  if (!current || now - current.startedAt >= WINDOW_MS) {
    requests.set(ip, { startedAt: now, count: 1 });
    return next();
  }
  if (current.count >= MAX_REQUESTS) {
    return res.status(429).json({ error: "Too many connection attempts. Try again shortly." });
  }
  current.count += 1;
  next();
}

app.post("/diag", (req, res) => { const { stage, detail, online, media } = req.body || {}; console.log(`[CLIENT_DIAG] ${String(stage || "unknown").slice(0,50)} detail=${String(detail || "").slice(0,180)} online=${!!online} media=${!!media}`); res.sendStatus(204); });
app.get("/", (_req, res) => res.status(200).send("Baby GPT voice service is running"));
app.get("/health", (_req, res) => res.status(200).json({ ok: true }));

app.post("/token", rateLimit, async (_req, res) => {
  const apiKey = process.env.OPENAI_API_KEY || process.env.AI;
  if (!apiKey) {
    return res.status(503).json({ error: "Voice service is not configured" });
  }

  try {
    const upstream = await fetch("https://api.openai.com/v1/realtime/client_secrets", {
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`,
        "Content-Type": "application/json"
      },
      body: JSON.stringify({
        session: {
          type: "realtime",
          model: "gpt-realtime-2.1",
          audio: { output: { voice: "marin" } }
        }
      })
    });

    const body = await upstream.json();
    return res.status(upstream.status).json(body);
  } catch (error) {
    console.error("Realtime token request failed:", error?.name || "unknown error");
    return res.status(502).json({ error: "Could not create a voice session" });
  }
});

const port = Number(process.env.PORT || 3000);
app.listen(port, "0.0.0.0", () => {
  console.log(`Baby GPT voice service listening on ${port}`);
});

// Realtime client-secret session configuration is deployed with this service.
