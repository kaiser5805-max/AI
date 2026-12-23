import express from "express";
const app = express();
app.use(express.json());
app.post("/token", async (_req, res) => {
  try {
    if (!process.env.OPENAI_API_KEY) return res.status(500).json({error:"OPENAI_API_KEY is not configured"});
    const upstream = await fetch("https://api.openai.com/v1/realtime/client_secrets", {
      method:"POST",
      headers:{"Authorization":`Bearer ${process.env.OPENAI_API_KEY}`,"Content-Type":"application/json"},
      body:JSON.stringify({session:{type:"realtime",model:"gpt-realtime-2.1",audio:{output:{voice:"shimmer"}}}})
    });
    const body = await upstream.json();
    return res.status(upstream.status).json(body);
  } catch (e) { return res.status(500).json({error:"Token service error"}); }
});
app.get("/", (_req,res)=>res.send("Baby GPT token service is running"));
app.listen(process.env.PORT || 3000, "0.0.0.0");
