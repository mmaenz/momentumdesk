package dev.momentumdesk.ai;

import java.util.List;

/** AI services that can read and rate news. Model lists are suggestions; any model id the provider accepts works. */
public enum AiProvider {
    NONE("Off", null, false, false, List.of()),
    /** Sentiment analysis, not a language model: no summary; catalyst from keywords. Needs AWS key ID + secret + region. */
    COMPREHEND("Amazon Comprehend (AWS)", "DetectSentiment", true, false, List.of("DetectSentiment")),
    ANTHROPIC("Claude (Anthropic)", "claude-opus-5-5", true, false,
            List.of("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5")),
    OPENAI("ChatGPT (OpenAI)", "gpt-5-mini", true, false, List.of("gpt-5-mini", "gpt-5", "gpt-5-nano", "gpt-4.1-mini")),
    GEMINI("Gemini (Google)", GeminiRatingClient.AUTO, true, false, List.of(GeminiRatingClient.AUTO, "gemini-3.5-flash-lite")),
    /** xAI Grok: OpenAI-compatible API at api.x.ai with JSON-schema output. */
    GROK("Grok (xAI)", "grok-4.3", true, false, List.of("grok-4.3", "grok-4.7", "grok-4.20-0309-non-reasoning")),
    /**
     * Hugging Face Inference Providers: one token, many open models (served by partners) through an OpenAI-compatible
     * router. No JSON schema guarantee across partners, so the prompt asks for JSON.
     */
    HUGGINGFACE("Hugging Face", "openai/gpt-oss-20b", true, false, List.of("openai/gpt-oss-20b", "openai/gpt-oss-120b",
            "meta-llama/Llama-3.3-70B-Instruct", "Qwen/Qwen3-235B-A22B-Instruct-2507")),
    /**
     * OpenRouter: one key and one prepaid balance for models of many labs (OpenAI, Anthropic, Google, DeepSeek, Meta …)
     * through an OpenAI-compatible API. Models with structured outputs get the JSON schema; the rest the instruction.
     */
    OPENROUTER("OpenRouter", "openai/gpt-5-mini", true, false, List.of("openai/gpt-5-mini", "anthropic/claude-haiku-5.5",
            "deepseek/deepseek-v4.1-flash", "openai/gpt-oss-120b")),
    /** Qwen via Alibaba Cloud Model Studio (international endpoint, Singapore), OpenAI-compatible, JSON mode. */
    QWEN("Qwen (Alibaba Cloud)", "qwen-plus", true, false, List.of("qwen-plus", "qwen-flash", "qwen3-max")),
    /**
     * Brave Answers API (the AI behind Brave Search / ask.brave.com): answers are grounded in a live web search. One
     * user message only, no system prompt and no JSON schema, so the instructions travel in the message.
     */
    BRAVE("Brave AI (Answers API)", "brave", true, false, List.of("brave", "brave-pro")),
    /** Any OpenAI-compatible server: Ollama, LM Studio, llama.cpp, vLLM, LocalAI. */
    LOCAL("Local AI (Ollama, LM Studio, …)", "llama3.1:8b", false, true, List.of("llama3.1:8b", "qwen2.5:7b", "mistral-nemo", "gemma3:12b"));

    public static final String DEFAULT_LOCAL_URL = "http://host.docker.internal:11434/v1";
    public static final String DEFAULT_AWS_REGION = "us-east-1";
    /** Regions where Amazon Comprehend is offered. */
    public static final List<String> AWS_REGIONS = List.of("us-east-1", "us-east-2", "us-west-2", "ca-central-1",
            "eu-west-1", "eu-west-2", "eu-central-1", "ap-south-1", "ap-southeast-1", "ap-southeast-2", "ap-northeast-1",
            "ap-northeast-2");

    public final String label;
    public final String defaultModel;
    public final boolean needsKey;
    public final boolean usesBaseUrl;
    public final List<String> models;

    AiProvider(String label, String defaultModel, boolean needsKey, boolean usesBaseUrl, List<String> models) {
        this.label = label;
        this.defaultModel = defaultModel;
        this.needsKey = needsKey;
        this.usesBaseUrl = usesBaseUrl;
        this.models = models;
    }

    /** The provider has a billing / cost API that an admin (xAI: management) key can read. */
    public boolean hasBillingApi() {
        return this == ANTHROPIC || this == OPENAI || this == GROK;
    }

    public boolean usesAwsCredentials() {
        return this == COMPREHEND;
    }

    public static AiProvider parse(String s) {
        if (s == null || s.isBlank()) return NONE;
        return switch (s.strip().toUpperCase()) {
            case "CLAUDE", "ANTHROPIC" -> ANTHROPIC;
            case "CHATGPT", "OPENAI", "GPT" -> OPENAI;
            case "GEMINI", "GOOGLE" -> GEMINI;
            case "GROK", "XAI", "X_AI" -> GROK;
            case "HUGGINGFACE", "HUGGING_FACE", "HF" -> HUGGINGFACE;
            case "OPENROUTER", "OPEN_ROUTER" -> OPENROUTER;
            case "QWEN", "ALIBABA", "DASHSCOPE", "MODEL_STUDIO" -> QWEN;
            case "LOCAL", "OLLAMA" -> LOCAL;
            case "BRAVE", "ASK_BRAVE", "BRAVE_AI" -> BRAVE;
            case "COMPREHEND", "AWS", "AMAZON", "AMAZON_COMPREHEND" -> COMPREHEND;
            case "NONE", "OFF", "NO" -> NONE;
            default -> throw new IllegalArgumentException("unknown AI provider: " + s);
        };
    }
}
