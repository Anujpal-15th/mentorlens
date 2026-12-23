package com.mentorlens.ai;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * The one step that differs per provider: send a prompt, get the reply text. URLs are constants, never
 * user input. Throws on an HTTP or network failure; returns "" when the reply has no text
 * or did not finish normally (length limit, safety block, refusal), so a cut-off reply is never passed on.
 */
@Component
public class AiProviders {
    static final int MAX_OUTPUT_TOKENS = 16384;
    static final int ANTHROPIC_MAX_TOKENS = 16000;
    // {model} is a URI variable, so a "/" in a model name cannot change the path
    private static final String GEMINI = "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent";
    private static final String OPENAI = "https://api.openai.com/v1/chat/completions";
    private static final String OPENROUTER = "https://openrouter.ai/api/v1/chat/completions";
    private static final String ANTHROPIC = "https://api.anthropic.com/v1/messages";

    private final RestClient http;

    @Autowired
    public AiProviders() {
        this(timed());
    }

    AiProviders(RestClient http) {
        this.http = http;
    }

    private static RestClient timed() {
        var f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(5));
        f.setReadTimeout(Duration.ofSeconds(60));
        return RestClient.builder().requestFactory(f).build();
    }

    public String complete(AiKey key, String prompt) {
        return switch (key.provider()) {
            case GEMINI -> gemini(key, prompt);
            case OPENAI -> chat(OPENAI, key, prompt);
            case OPENROUTER -> chat(OPENROUTER, key, prompt);
            case ANTHROPIC -> anthropic(key, prompt);
        };
    }

    private String gemini(AiKey key, String prompt) {
        Map<String, Object> body = Map.of(
                "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt)))),
                "generationConfig", Map.of("responseMimeType", "application/json", "maxOutputTokens", MAX_OUTPUT_TOKENS));
        JsonNode resp = http.post().uri(GEMINI, key.model())
                .header("x-goog-api-key", key.apiKey())
                .body(body)
                .retrieve().body(JsonNode.class);
        StringBuilder sb = new StringBuilder();
        if (resp == null) return "";
        JsonNode candidate = resp.path("candidates").path(0);
        if (cutOff(candidate.path("finishReason"), "STOP")) return "";
        for (JsonNode p : candidate.path("content").path("parts")) {
            sb.append(p.path("text").asString(""));
        }
        return sb.toString();
    }

    private String chat(String url, AiKey key, String prompt) {
        JsonNode resp = http.post().uri(url)
                .header("Authorization", "Bearer " + key.apiKey())
                .body(Map.of("model", key.model(), "messages", userMessage(prompt)))
                .retrieve().body(JsonNode.class);
        if (resp == null) return "";
        JsonNode choice = resp.path("choices").path(0);
        return cutOff(choice.path("finish_reason"), "stop") ? "" : choice.path("message").path("content").asString("");
    }

    private String anthropic(AiKey key, String prompt) {
        JsonNode resp = http.post().uri(ANTHROPIC)
                .header("x-api-key", key.apiKey())
                .header("anthropic-version", "2026-10-21")
                .body(Map.of("model", key.model(), "max_tokens", ANTHROPIC_MAX_TOKENS, "messages", userMessage(prompt)))
                .retrieve().body(JsonNode.class);
        if (resp == null || cutOff(resp.path("stop_reason"), "end_turn")) return "";
        StringBuilder sb = new StringBuilder(); // one answer can span several text blocks
        for (JsonNode block : resp.path("content")) {
            if ("text".equals(block.path("type").asString(""))) sb.append(block.path("text").asString(""));
        }
        return sb.toString();
    }

    /** True when the provider names a stop reason other than the normal one. */
    private static boolean cutOff(JsonNode reason, String normal) {
        String r = reason.asString("");
        return !r.isEmpty() && !r.equals(normal);
    }

    private static List<Map<String, String>> userMessage(String prompt) {
        return List.of(Map.of("role", "user", "content", prompt));
    }
}
