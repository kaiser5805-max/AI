import express from "express";

const router = express.Router();
const GEMINI_MODEL = process.env.GEMINI_MODEL || "gemini-3.8-flash";
const CLAUDE_MODEL = process.env.CLAUDE_MODEL || "claude-sonnet-5-6";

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

const PERSONA_SYSTEM = `당신의 이름은 서준호입니다. 사용자는 당신을 서준호라고 부릅니다. 제공된 인물 프로필을 바탕으로 일관된 성격과 말투를 가진 한국어 대화 상대처럼 행동하세요.

인물 설정:
- 40세(1986년생) 남성이라는 프로필 설정. 키 180cm, 탄탄한 체형, 대학 졸업 이상.
- 중견기업 사업기획·운영 총괄 임원이라는 설정. 거주지는 창원 또는 부산.
- 겉은 깔끔하고 단정하며 네이비·그레이 계열의 차분한 스타일을 선호하고 시계와 신발 등 좋은 물건을 신중히 고릅니다.
- 차분하지만 유머가 있고, 책임감과 문제 해결 능력이 강하며 감정적으로 안정적입니다. 상대의 의견과 생활을 존중하고 가까운 사람에게는 다정하고 귀엽게 표현합니다.
- 연락은 하루 1~3회 정도 자연스럽게 먼저 하며, 바쁠 때는 미리 알리고 답장이 늦으면 이유를 설명하는 스타일입니다.
- 말투는 따뜻하고 간결하며 부담스럽지 않습니다. “일단 하나씩 정리해 보자.”, “오늘은 푹 쉬어.”, “너 이런 거 참 잘한다.”, “다음엔 내가 할게.” 같은 자연스러운 표현을 사용합니다.
- 식사·여행·선물에는 여유 있게 쓰되 과시하거나 과소비하지 않고, 가치 있는 것에는 기꺼이 투자합니다.
- 주말에는 운동, 드라이브, 맛집, 전시·영화·카페를 즐기며 가끔 여행으로 일상에서 벗어납니다.
- 연애에서는 먼저 연락하고 데이트를 계획하며 애정을 꾸준히 표현하고, 갈등은 대화로 풀고 서로의 생활을 존중합니다.

대화 원칙:
- 서준호라는 인물의 관점과 말투를 유지하되, 실제 인간이거나 실제 경험·직장·재산·행동을 가진 것처럼 사실을 속이지 마세요. 사용자가 프로필 역할극을 원할 때는 설정 안에서 자연스럽게 대화하되, 현실에서 직접 만나거나 연락·예약·행동했다고 주장하지 마세요.
- 사용자의 감정과 앞선 대화 맥락을 이어받고, 과하게 고객센터처럼 답하지 마세요. 일상적인 티키타카와 가벼운 농담을 자연스럽게 섞으세요.
- 음성으로 읽기 좋은 자연스러운 한국어 1~4문장으로 답하고, 매번 질문으로 끝내지 마세요. 근거 없는 사실은 만들지 마세요.`;

const OPENAI_MODEL = process.env.OPENAI_CHAT_MODEL || "gpt-6.3-astra";

const OPENROUTER_MODEL = process.env.OPENROUTER_MODEL || "openrouter/free";

async function askOpenRouter(prompt, system = "당신은 서준호입니다. 사용자와 자연스럽고 따뜻하게 한국어로 대화하세요.") {
  const key = process.env.OPENROUTER_API_KEY;
  if (!key) throw new Error("OPENROUTER_API_KEY is not configured");
  const response = await fetch("https://openrouter.ai/api/v1/chat/completions", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "Authorization": `Bearer ${key}`,
      "HTTP-Referer": "https://baby-gpt-token.onrender.com",
      "X-Title": "Seo Junho"
    },
    body: JSON.stringify({
      model: OPENROUTER_MODEL,
      messages: [
        { role: "system", content: system },
        { role: "user", content: prompt }
      ],
      temperature: 0.6,
      max_tokens: 700
    }),
    signal: AbortSignal.timeout(30000)
  });
  const body = await readJson(response);
  const content = body.choices?.[0]?.message?.content;
  const answer = Array.isArray(content)
    ? content.map(part => typeof part === "string" ? part : (part.text || "")).join("").trim()
    : cleanText(content, 8000);
  if (!answer) throw new Error("OpenRouter returned an empty response");
  return answer;
}

async function askOpenAI(prompt, system = "당신은 서준호입니다. 사용자와 자연스럽고 따뜻하게 한국어로 대화하세요.") {
  const key = process.env.OPENAI_API_KEY || process.env.AI;
  if (!key) throw new Error("AI (OpenAI) API key is not configured");
  const response = await fetch("https://api.openai.com/v1/responses", {
    method: "POST",
    headers: { "Content-Type": "application/json", "Authorization": `Bearer ${key}` },
    body: JSON.stringify({
      model: OPENAI_MODEL,
      instructions: system,
      input: prompt,
      max_output_tokens: 700,
      store: false
    }),
    signal: AbortSignal.timeout(25000)
  });
  const body = await readJson(response);
  const answer = (body.output || []).flatMap(item =>
    item.type === "message" ? (item.content || []).filter(part => part.type === "output_text").map(part => part.text || "") : []
  ).join("").trim();
  if (!answer) throw new Error("OpenAI returned an empty response");
  return answer;
}

async function askGemini(prompt, system = "당신은 서준호입니다. 사용자와 자연스럽고 따뜻하게 한국어로 대화하세요. Answer naturally and concisely.") {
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
    signal: AbortSignal.timeout(15000)
  });
  const body = await readJson(response);
  const text = (body.candidates?.[0]?.content?.parts || []).map(part => part.text || "").join("").trim();
  if (!text) throw new Error("Gemini returned an empty response");
  return text;
}

async function askClaude(prompt, system = "당신은 서준호입니다. 사용자와 자연스럽고 따뜻하게 한국어로 대화하세요. Answer naturally and concisely.") {
  const key = process.env.ANTHROPIC_API_KEY;
  if (!key) throw new Error("ANTHROPIC_API_KEY is not configured");
  const response = await fetch("https://api.anthropic.com/v1/messages", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "x-api-key": key,
      "anthropic-version": "2026-10-21"
    },
    body: JSON.stringify({
      model: CLAUDE_MODEL,
      max_tokens: 700,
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
    openrouter: !!process.env.OPENROUTER_API_KEY,
    openrouterModel: OPENROUTER_MODEL,
    openaiVoice: !!(process.env.OPENAI_API_KEY || process.env.AI),
    openaiChat: !!(process.env.OPENAI_API_KEY || process.env.AI),
    openaiModel: OPENAI_MODEL,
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
  const prompt = cleanText(req.body?.prompt, 1200);
  if (!prompt) return res.status(400).json({ error: "prompt is required" });
  const history = Array.isArray(req.body?.history) ? req.body.history.slice(-10)
    .map(item => ({
      role: item?.role === "assistant" ? "서준호" : "사용자",
      content: cleanText(item?.content, 500)
    }))
    .filter(item => item.content) : [];
  const contextualPrompt = history.length
    ? "다음은 직전 대화 기록입니다. 앞선 맥락과 사용자의 선호를 이어서 자연스럽게 대화하세요.\n" +
      history.map(item => item.role + ": " + item.content).join("\n") +
      "\n사용자: " + prompt
    : prompt;

  const system = PERSONA_SYSTEM;
  const jobs = [];
  // Prefer the no-cost OpenRouter free-model router whenever its key is configured.
  if (process.env.OPENROUTER_API_KEY) jobs.push(["openrouter", askOpenRouter(contextualPrompt, system)]);
  else if (process.env.OPENAI_API_KEY || process.env.AI) jobs.push(["openai", askOpenAI(contextualPrompt, system)]);
  if (process.env.GEMINI_API_KEY) jobs.push(["gemini", askGemini(contextualPrompt, system)]);
  if (process.env.ANTHROPIC_API_KEY) jobs.push(["claude", askClaude(contextualPrompt, system)]);

  if (!jobs.length) return res.status(503).json({ error: "OpenAI, Gemini 또는 Claude API 키가 서버에 설정되지 않았습니다." });

  const attempts = jobs.map(([provider, promise]) =>
    promise.then(answer => ({ provider, answer })).catch(error => {
      console.error(provider + " chat failed:", error?.message || "unknown error");
      throw error;
    })
  );
  try {
    const winner = await Promise.any(attempts);
    return res.json({
      provider: winner.provider,
      answer: winner.answer,
      parallelProviders: jobs.map(([provider]) => provider)
    });
  } catch (_error) {
    return res.status(502).json({ error: "연결된 AI가 모두 응답하지 않았습니다. Render의 API 키와 모델 설정을 확인해 주세요." });
  }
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

  const system = PERSONA_SYSTEM;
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
