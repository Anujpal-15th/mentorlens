package com.mentorlens.ai;

import com.mentorlens.auth.UserRepository;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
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
    private static final String ANTHROPIC_VERSION = "2026-10-21";
    private static final String ANTHROPIC = "https://api.anthropic.com/v1/messages";

    private static final String GEMINI_MODELS = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1";
    private static final String OPENAI_MODELS = "https://api.openai.com/v1/models";
    private static final String OPENROUTER_KEY = "https://openrouter.ai/api/v1/key";
    private static final String ANTHROPIC_MODELS = "https://api.anthropic.com/v1/models?limit=100";
    // general models only: "gpt-5-mini" and "gpt-5", not dated, audio, image, search or codex versions
    private static final Pattern GPT = Pattern.compile("gpt-(\\d+(?:\\.\\d+)?)(-mini)?");

    private final RestClient http;
    private final UserRepository users;

    @Autowired
    public AiProviders(UserRepository users) {
        this(timed(), users);
    }

    AiProviders(RestClient http, UserRepository users) {
        this.http = http;
        this.users = users;
    }

    private static RestClient timed() {
        var f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(5));
        f.setReadTimeout(Duration.ofSeconds(60));
        return RestClient.builder().requestFactory(f).build();
    }

    /**
     * Asks the provider which models this key may use and picks one. Also proves that the key works: it throws
     * RestClientResponseException when the provider refuses it. Null when the key has no suitable model.
     */
    public String pickModel(AiProvider provider, String apiKey) {
        return switch (provider) {
            case GEMINI -> { // Google keeps this name pointing at its current Flash model
                list(GEMINI_MODELS, "x-goog-api-key", apiKey);
                yield "gemini-flash-latest";
            }
            case OPENROUTER -> { // OpenRouter chooses the model for each request
                list(OPENROUTER_KEY, "Authorization", "Bearer " + apiKey);
                yield "openrouter/auto";
            }
            case OPENAI -> newestGpt(list(OPENAI_MODELS, "Authorization", "Bearer " + apiKey).path("data"));
            case ANTHROPIC -> newestOpus(list(ANTHROPIC_MODELS, "x-api-key", apiKey).path("data"));
        };
    }

    private JsonNode list(String url, String header, String value) {
        JsonNode body = http.get().uri(url).header(header, value)
                .header("anthropic-version", ANTHROPIC_VERSION) // the other providers ignore it
                .retrieve().body(JsonNode.class);
        if (body == null) throw new IllegalStateException("empty model list");
        return body;
    }

    /** The highest version, and its smaller "-mini" when there is one, because the student pays for it. */
    private static String newestGpt(JsonNode models) {
        List<String> ids = new ArrayList<>();
        for (JsonNode m : models) {
            String id = m.path("id").asString("");
            if (GPT.matcher(id).matches()) ids.add(id);
        }
        return ids.stream().max(Comparator.comparingDouble(AiProviders::version).thenComparing(id -> id.endsWith("-mini")))
                .orElse(null);
    }

    private static double version(String id) {
        Matcher m = GPT.matcher(id);
        return m.matches() ? Double.parseDouble(m.group(1)) : 0;
    }

    /** Anthropic lists the newest first. */
    private static String newestOpus(JsonNode models) {
        String any = null;
        for (JsonNode m : models) {
            if (!"active".equals(m.path("lifecycle").asString("active"))) continue;
            if ("opus".equals(m.path("line").asString(""))) return m.path("id").asString();
            if (any == null) any = m.path("id").asString();
        }
        return any;
    }

    /** Uses the model picked when the key was saved. Picks again, and saves it, when there is none or it is gone. */
    public String complete(AiKey key, String prompt) {
        HttpClientErrorException refused = null;
        if (key.model() != null) {
            try {
                return send(key, prompt);
            } catch (HttpClientErrorException.NotFound | HttpClientErrorException.BadRequest e) {
                refused = e; // retired since, or a wrong name from when students typed it (OpenRouter answers 400)
            }
        }
        String model = pickModel(key.provider(), key.apiKey());
        if (model == null) throw new IllegalStateException("no suitable model for this key");
        if (refused != null && model.equals(key.model())) throw refused; // the model was not the problem
        String reply = send(new AiKey(key.provider(), model, key.apiKey()), prompt);
        if (key.owner() != null) users.saveAiModel(key.owner(), key.provider(), model);
        return reply;
    }

    private String send(AiKey key, String prompt) {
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
                .header("anthropic-version", ANTHROPIC_VERSION)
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
