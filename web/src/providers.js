export const providers = [
  {
    "name": "OpenAI",
    "group": "国际",
    "url": "https://api.openai.com/v1/chat/completions",
    "model": "gpt-4o-mini",
    "desc": "OpenAI"
  },
  {
    "name": "Claude",
    "group": "国际",
    "url": "https://api.anthropic.com/v1/chat/completions",
    "model": "claude-sonnet-5-5",
    "desc": "Anthropic 兼容接口（预览）"
  },
  {
    "name": "Gemini",
    "group": "国际",
    "url": "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
    "model": "gemini-2.5-flash",
    "desc": "Google 兼容接口"
  },
  {
    "name": "DeepSeek",
    "group": "国内",
    "url": "https://api.deepseek.com/chat/completions",
    "model": "deepseek-flash",
    "desc": "深度求索"
  },
  {
    "name": "通义千问",
    "group": "国内",
    "url": "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
    "model": "qwen-plus",
    "desc": "阿里云百炼"
  },
  {
    "name": "Kimi",
    "group": "国内",
    "url": "https://api.moonshot.cn/v1/chat/completions",
    "model": "kimi-k2.5",
    "desc": "月之暗面"
  },
  {
    "name": "智谱 GLM",
    "group": "国内",
    "url": "https://open.bigmodel.cn/api/paas/v4/chat/completions",
    "model": "glm-4.7-flash",
    "desc": "智谱开放平台"
  },
  {
    "name": "火山方舟",
    "group": "国内",
    "url": "https://ark.cn-beijing.volces.com/api/v3/chat/completions",
    "model": "doubao-seed-2-1-pro-260915",
    "desc": "豆包"
  },
  {
    "name": "硅基流动",
    "group": "国内",
    "url": "https://api.siliconflow.cn/v1/chat/completions",
    "model": "deepseek-ai/DeepSeek-V3.2",
    "desc": "聚合模型"
  },
  {
    "name": "MiniMax",
    "group": "国内",
    "url": "https://api.minimaxi.com/v1/chat/completions",
    "model": "MiniMax-M2.5",
    "desc": "海螺 AI"
  },
  {
    "name": "OpenRouter",
    "group": "国际",
    "url": "https://openrouter.ai/api/v1/chat/completions",
    "model": "openai/gpt-4o-mini",
    "desc": "聚合模型"
  },
  {
    "name": "xAI",
    "group": "国际",
    "url": "https://api.x.ai/v1/chat/completions",
    "model": "grok-4",
    "desc": "Grok"
  },
  {
    "name": "Mistral",
    "group": "国际",
    "url": "https://api.mistral.ai/v1/chat/completions",
    "model": "mistral-small-latest",
    "desc": "Mistral AI"
  },
  {
    "name": "Groq",
    "group": "国际",
    "url": "https://api.groq.com/openai/v1/chat/completions",
    "model": "llama-3.3-70b-versatile",
    "desc": "推理服务"
  },
  {
    "name": "Ollama",
    "group": "本地",
    "url": "http://127.0.0.1:11434/v1/chat/completions",
    "model": "qwen3:4b",
    "desc": "需先下载模型"
  },
  {
    "name": "LM Studio",
    "group": "本地",
    "url": "http://127.0.0.1:1234/v1/chat/completions",
    "model": "",
    "desc": "需先启动模型服务"
  },
  {
    "name": "腾讯混元",
    "group": "国内",
    "url": "https://tokenhub.tencentmaas.com/v1/chat/completions",
    "model": "hy4-flash",
    "desc": "腾讯云 TokenHub"
  },
  {
    "name": "百度千帆",
    "group": "国内",
    "url": "https://qianfan.baidubce.com/v2/chat/completions",
    "model": "ernie-4.5-21b-a3b",
    "desc": "百度智能云"
  },
  {
    "name": "阶跃星辰",
    "group": "国内",
    "url": "https://api.stepfun.com/v1/chat/completions",
    "model": "",
    "desc": "Step 开放平台"
  },
  {
    "name": "小米 MiMo",
    "group": "国内",
    "url": "https://api.xiaomimimo.com/v1/chat/completions",
    "model": "mimo-v2.5-pro",
    "desc": "MiMo 开放平台"
  }
]
