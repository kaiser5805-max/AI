import express from "express";

const router = express.Router();
const GEMINI_MODEL = process.env.GEMINI_MODEL || "gemini-2.5-flash";
const CLAUDE_MODEL = process.env.CLAUDE_MODEL || "claude-opus-5-6";

function cleanText(value, max = 5000) {
  return typeof value === "string" ? value.trim().slice(0, max) : "";
}

async function readJson(response) {
  const raw = await response.text();
  let body;
  try { body = JSON.parse(raw); } catch { body = { error: raw.slice(0, 500) }; }
  if (!response.ok) {
    const message = body?.error?.message || body?.error || `Provider returned HTTP ${response.status}`;
    throw new Error(String(message).slice(0, 350));
  }
  return body;
}

async function askGemini(prompt, system = "You are a careful, helpful Korean conversational assistant. Answer naturally and concisely.") {
  const key = process.env.GEMINI_API_KEY;
  if (!key) throw new Error("GEMINI_API_KEY is not configured");
  const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(GEMINI_MODEL)}:generateContent`;
  const response = await fetch(url, {
    method: "POST",
    headers: { "Content-Type": "application/json", "x-goog-api-key": key },
    body: JSON.stringify({
      systemInstruction: { parts: [{ text: system }] },
      contents: [{ role: "user", parts: [{ text: prompt }] }],
      generationConfig: { temperature: 0.6, maxOutputTokens: 700 }
    }),
    signal: AbortSignal.timeout(30000)
  });
  const body = await readJson(response);
  const text = (body.candidates?.[0]?.content?.parts || []).map(part => part.text || "").join("").trim();
  if (!text) throw new Error("Gemini returned an empty response");
  return text;
}

async function askClaude(prompt, system = "You are a careful, helpful Korean conversational assistant. Answer naturally and concisely.") {
  const key = process.env.ANTHROPIC_API_KEY;
  if (!key) throw new Error("ANTHROPIC_API_KEY is not configured");
  const response = await fetch("https://api.anthropic.com/v1/messages", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "x-api-key": key,
      "anthropic-version": "2023-06-01"
    },
    body: JSON.stringify({
      model: CLAUDE_MODEL,
      max_tokens: 700,
      temperature: 0.6,
      system,
      messages: [{ role: "user", content: prompt }]
    }),
    signal: AbortSignal.timeout(30000)
  });
  const body = await readJson(response);
  const text = (body.content || []).filter(part => part.type === "text").map(part => part.text).join("").trim();
  if (!text) throw new Error("Claude returned an empty response");
  return text;
}

router.get("/status", (_req, res) => {
  res.json({
    openaiVoice: !!(process.env.OPENAI_API_KEY || process.env.AI),
    gemini: !!process.env.GEMINI_API_KEY,
    claude: !!process.env.ANTHROPIC_API_KEY,
    geminiModel: GEMINI_MODEL,
    claudeModel: CLAUDE_MODEL
  });
});

router.post("/gemini", async (req, res) => {
  const prompt = cleanText(req.body?.prompt);
  if (!prompt) return res.status(400).json({ error: "prompt is required" });
  try {
    const answer = await askGemini(prompt);
    res.json({ provider: "gemini", model: GEMINI_MODEL, answer });
  } catch (error) {
    console.error("Gemini request failed:", error.message);
    res.status(error.message.includes("not configured") ? 503 : 502).json({ error: error.message });
  }
});

router.post("/claude", async (req, res) => {
  const prompt = cleanText(req.body?.prompt);
  if (!prompt) return res.status(400).json({ error: "prompt is required" });
  try {
    const answer = await askClaude(prompt);
    res.json({ provider: "claude", model: CLAUDE_MODEL, answer });
  } catch (error) {
    console.error("Claude request failed:", error.message);
    res.status(error.message.includes("not configured") ? 503 : 502).json({ error: error.message });
  }
});

router.post("/chat", async (req, res) => {
  const prompt = cleanText(req.body?.prompt, 3500);
  if (!prompt) return res.status(400).json({ error: "prompt is required" });

  const system = "당신은 한국어 음성 비서 자비스입니다. 사용자의 말에 자연스럽고 친근하게 반응하세요. 답변은 음성으로 읽기 좋게 1~4문장으로 간결하게 작성하세요. 근거 없는 사실을 만들지 마세요.";
  const jobs = [];
  if (process.env.GEMINI_API_KEY) jobs.push(["gemini", askGemini(prompt, system)]);
  if (process.env.ANTHROPIC_API_KEY) jobs.push(["claude", askClaude(prompt, system)]);

  if (!jobs.length) return res.status(503).json({ error: "Gemini 또는 Claude API 키가 서버에 설정되지 않았습니다." });

  const settled = await Promise.allSettled(jobs.map(([, promise]) => promise));
  const answers = {};
  settled.forEach((result, index) => {
    if (result.status === "fulfilled") answers[jobs[index][0]] = result.value;
    else console.error(jobs[index][0] + " chat failed:", result.reason?.message || "unknown error");
  });

  if (!Object.keys(answers).length) {
    return res.status(502).json({ error: "연결된 AI가 모두 응답하지 않았습니다. 서버의 AI 키와 모델 설정을 확인해 주세요." });
  }

  if (answers.gemini && answers.claude) {
    try {
      const combined = await askGemini(
        "아래 두 답변의 정확한 공통 내용을 통합해 사용자에게 직접 말할 최종 답변만 1~4문장으로 작성하세요.\n질문: " + prompt + "\nGemini: " + answers.gemini + "\nClaude: " + answers.claude,
        system
      );
      return res.json({ provider: "gemini+claude", answer: combined });
    } catch (error) {
      console.error("AI synthesis failed:", error.message);
      return res.json({ provider: "gemini+claude", answer: answers.gemini, synthesisWarning: true });
    }
  }

  const provider = answers.gemini ? "gemini" : "claude";
  return res.json({ provider, answer: answers[provider] });
});

router.post("/ensemble", async (req, res) => {
  const prompt = cleanText(req.body?.prompt, 3500);
  if (!prompt) return res.status(400).json({ error: "prompt is required" });
  if (!process.env.GEMINI_API_KEY || !process.env.ANTHROPIC_API_KEY) {
    return res.status(503).json({
      error: "Both AI providers need API keys",
      missing: [
        ...(!process.env.GEMINI_API_KEY ? ["GEMINI_API_KEY"] : []),
        ...(!process.env.ANTHROPIC_API_KEY ? ["ANTHROPIC_API_KEY"] : [])
      ]
    });
  }

  const system = "당신은 한국어 음성 비서 자비스의 전문 보조 AI입니다. 사용자의 질문에 정확하고 실용적으로 답하세요. 근거 없는 사실을 만들지 말고, 모르면 모른다고 하세요. 답변은 간결하고 자연스러운 한국어로 작성하세요.";
  const [gemini, claude] = await Promise.allSettled([
    askGemini(prompt, system),
    askClaude(prompt, system)
  ]);

  const geminiAnswer = gemini.status === "fulfilled" ? gemini.value : "";
  const claudeAnswer = claude.status === "fulfilled" ? claude.value : "";
  if (!geminiAnswer && !claudeAnswer) {
    console.error("Both AI providers failed", {
      gemini: gemini.status === "rejected" ? gemini.reason?.message : "empty",
      claude: claude.status === "rejected" ? claude.reason?.message : "empty"
    });
    return res.status(502).json({ error: "Gemini and Claude requests both failed" });
  }

  try {
    const synthesisPrompt = [
      "아래는 같은 질문에 대한 Gemini와 Claude의 답변입니다.",
      "두 답변의 공통된 정확한 내용은 통합하고, 차이가 있으면 신중하게 정리하세요.",
      "사용자에게 직접 말하는 최종 답변만 작성하세요. AI 이름이나 내부 검토 과정은 언급하지 마세요.",
      "짧은 음성 대화에 적합한 자연스러운 한국어 1~4문장으로 답하세요.",
      "",
      "사용자 질문:", prompt,
      "",
      "Gemini:", geminiAnswer || "(응답 실패)",
      "",
      "Claude:", claudeAnswer || "(응답 실패)"
    ].join("\n");
    const finalAnswer = await askGemini(synthesisPrompt, system);
    return res.json({
      provider: "gemini+claude",
      answer: finalAnswer,
      contributors: { gemini: !!geminiAnswer, claude: !!claudeAnswer }
    });
  } catch (error) {
    const fallback = geminiAnswer && claudeAnswer
      ? `두 AI의 의견을 정리했어. Gemini 의견: ${geminiAnswer} Claude 의견: ${claudeAnswer}`
      : geminiAnswer || claudeAnswer;
    return res.json({
      provider: geminiAnswer && claudeAnswer ? "gemini+claude-unsynthesized" : (geminiAnswer ? "gemini" : "claude"),
      answer: fallback,
      contributors: { gemini: !!geminiAnswer, claude: !!claudeAnswer },
      synthesisWarning: error.message
    });
  }
});

export default router;
