package com.mentorlens.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import com.mentorlens.auth.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

class AiProvidersTest {
    private static final String CHAT = "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"hi\"}}]}";

    private final RestClient.Builder builder = RestClient.builder();
    private final UserRepository users = org.mockito.Mockito.mock(UserRepository.class);
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final AiProviders providers = new AiProviders(builder.build(), users);

    private String ask(AiProvider p, String model) {
        return providers.complete(new AiKey(p, model, "secret-key"), "the prompt");
    }

    private void replies(String url, String json) {
        server.expect(requestTo(url)).andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    private void expectChat(String url) {
        server.expect(requestTo(url)).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer secret-key"))
                .andExpect(content().json(
                        "{\"model\":\"m1\",\"messages\":[{\"role\":\"user\",\"content\":\"the prompt\"}]}"))
                .andRespond(withSuccess(CHAT, MediaType.APPLICATION_JSON));
    }

    @Test
    void aModelPickedOnFirstUseIsSavedForItsOwner() {
        var owner = java.util.UUID.randomUUID();
        replies("https://openrouter.ai/api/v1/key", "{}");
        replies("https://openrouter.ai/api/v1/chat/completions", CHAT);
        assertThat(providers.complete(new AiKey(AiProvider.OPENROUTER, null, "secret-key", owner), "the prompt")).isEqualTo("hi");
        org.mockito.Mockito.verify(users).saveAiModel(owner, AiProvider.OPENROUTER, "openrouter/auto");
    }

    @Test
    void openAiReadsTheFirstChoice() {
        expectChat("https://api.openai.com/v1/chat/completions");
        assertThat(ask(AiProvider.OPENAI, "m1")).isEqualTo("hi");
        server.verify();
    }

    @Test
    void openRouterUsesItsOwnFixedUrl() {
        expectChat("https://openrouter.ai/api/v1/chat/completions");
        assertThat(ask(AiProvider.OPENROUTER, "m1")).isEqualTo("hi");
        server.verify();
    }

    @Test
    void anthropicSendsItsHeadersAndReadsTheTextBlock() {
        server.expect(requestTo("https://api.anthropic.com/v1/messages"))
                .andExpect(header("x-api-key", "secret-key"))
                .andExpect(header("anthropic-version", "2026-10-21"))
                .andExpect(header("content-type", "application/json"))
                .andExpect(content().json("{\"model\":\"claude-opus-5-6\",\"max_tokens\":16000,"
                        + "\"messages\":[{\"role\":\"user\",\"content\":\"the prompt\"}]}"))
                .andRespond(withSuccess("{\"stop_reason\":\"end_turn\",\"content\":[{\"type\":\"thinking\","
                        + "\"thinking\":\"\"},{\"type\":\"text\",\"text\":\"hi\"}]}", MediaType.APPLICATION_JSON));
        assertThat(ask(AiProvider.ANTHROPIC, "claude-opus-5-6")).isEqualTo("hi");
        server.verify();
    }

    @Test
    void anthropicRefusalIsNoReply() {
        replies("https://api.anthropic.com/v1/messages",
                "{\"stop_reason\":\"refusal\",\"content\":[{\"type\":\"text\",\"text\":\"no\"}]}");
        assertThat(ask(AiProvider.ANTHROPIC, "claude-opus-5-6")).isEmpty();
    }

    @Test
    void severalTextPartsAreJoined() {
        replies("https://api.anthropic.com/v1/messages", "{\"stop_reason\":\"end_turn\",\"content\":["
                + "{\"type\":\"text\",\"text\":\"h\"},{\"type\":\"text\",\"text\":\"i\"}]}");
        assertThat(ask(AiProvider.ANTHROPIC, "claude-opus-5-6")).isEqualTo("hi");
        server.reset();
        replies("https://generativelanguage.googleapis.com/v1beta/models/m1:generateContent",
                "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":["
                        + "{\"text\":\"h\"},{\"text\":\"i\"}]}}]}");
        assertThat(ask(AiProvider.GEMINI, "m1")).isEqualTo("hi");
    }

    @Test
    void aCutOffReplyIsNoReply() {
        String anthropic = "https://api.anthropic.com/v1/messages";
        for (String reason : new String[] {"max_tokens", "model_context_window_exceeded", "pause_turn"}) {
            server.reset();
            replies(anthropic, "{\"stop_reason\":\"" + reason
                    + "\",\"content\":[{\"type\":\"text\",\"text\":\"half\"}]}");
            assertThat(ask(AiProvider.ANTHROPIC, "m1")).as(reason).isEmpty();
        }
        for (String reason : new String[] {"MAX_TOKENS", "SAFETY", "RECITATION"}) {
            server.reset();
            replies("https://generativelanguage.googleapis.com/v1beta/models/m1:generateContent",
                    "{\"candidates\":[{\"finishReason\":\"" + reason
                            + "\",\"content\":{\"parts\":[{\"text\":\"half\"}]}}]}");
            assertThat(ask(AiProvider.GEMINI, "m1")).as(reason).isEmpty();
        }
        for (String reason : new String[] {"length", "content_filter", "error"}) {
            server.reset();
            replies("https://openrouter.ai/api/v1/chat/completions", "{\"choices\":[{\"finish_reason\":\""
                    + reason + "\",\"message\":{\"content\":\"half\"}}]}");
            assertThat(ask(AiProvider.OPENROUTER, "m1")).as(reason).isEmpty();
        }
    }

    @Test
    void openAiRefusalHasNoText() {
        replies("https://api.openai.com/v1/chat/completions", "{\"choices\":[{\"finish_reason\":\"stop\","
                + "\"message\":{\"content\":null,\"refusal\":\"no\"}}]}");
        assertThat(ask(AiProvider.OPENAI, "m1")).isEmpty();
    }

    @Test
    void geminiModelNameCannotChangeThePath() {
        replies("https://generativelanguage.googleapis.com/v1beta/models/..%2F..%2Ffiles:generateContent",
                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"hi\"}]}}]}");
        assertThat(ask(AiProvider.GEMINI, "../../files")).isEqualTo("hi");
        server.verify();
    }

    @Test
    void errorStatusThrowsForEveryProvider() {
        for (AiProvider p : AiProvider.values()) {
            server.reset();
            server.expect(requestTo(org.hamcrest.Matchers.any(String.class)))
                    .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
            assertThatThrownBy(() -> ask(p, "m1")).as(p.name()).isInstanceOf(RestClientResponseException.class);
        }
    }

    @Test
    void picksTheNewestGeneralGptAndPrefersMini() {
        replies("https://api.openai.com/v1/models", models("gpt-4o", "gpt-5", "gpt-5.2", "gpt-5.2-mini", "gpt-5.2-codex",
                "gpt-5.2-2026-01-01", "gpt-6-audio", "gpt-10.1", "whisper-1"));
        assertThat(providers.pickModel(AiProvider.OPENAI, "k")).isEqualTo("gpt-10.1");
        server.reset();
        replies("https://api.openai.com/v1/models", models("gpt-5.2", "gpt-5.2-mini", "gpt-5-mini"));
        assertThat(providers.pickModel(AiProvider.OPENAI, "k")).isEqualTo("gpt-5.2-mini");
        server.reset();
        replies("https://api.openai.com/v1/models", models("whisper-1"));
        assertThat(providers.pickModel(AiProvider.OPENAI, "k")).isNull();
    }

    @Test
    void picksTheNewestActiveOpus() {
        server.expect(requestTo("https://api.anthropic.com/v1/models?limit=100")).andExpect(header("x-api-key", "k"))
                .andRespond(withSuccess("{\"data\":[{\"id\":\"s\",\"line\":\"sonnet\",\"lifecycle\":\"active\"},"
                        + "{\"id\":\"o9\",\"line\":\"opus\",\"lifecycle\":\"deprecated\"},"
                        + "{\"id\":\"o8\",\"line\":\"opus\",\"lifecycle\":\"active\"}]}", MediaType.APPLICATION_JSON));
        assertThat(providers.pickModel(AiProvider.ANTHROPIC, "k")).isEqualTo("o8");
    }

    @Test
    void geminiAndOpenRouterCheckTheKeyAndUseTheirOwnAutomaticName() {
        replies("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1", "{\"models\":[]}");
        assertThat(providers.pickModel(AiProvider.GEMINI, "k")).isEqualTo("gemini-flash-latest");
        server.reset();
        replies("https://openrouter.ai/api/v1/key", "{\"data\":{}}");
        assertThat(providers.pickModel(AiProvider.OPENROUTER, "k")).isEqualTo("openrouter/auto");
        server.reset();
        server.expect(requestTo("https://openrouter.ai/api/v1/key")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertThatThrownBy(() -> providers.pickModel(AiProvider.OPENROUTER, "k"))
                .isInstanceOf(RestClientResponseException.class);
    }

    @Test
    void aMissingOrRetiredModelIsPickedAgain() {
        for (String old : new String[] {null, "gone"}) {
            if (old != null) {
                server.expect(requestTo("https://api.openai.com/v1/chat/completions")).andRespond(withStatus(HttpStatus.NOT_FOUND));
            }
            replies("https://api.openai.com/v1/models", models("gpt-5"));
            server.expect(requestTo("https://api.openai.com/v1/chat/completions"))
                    .andExpect(content().json("{\"model\":\"gpt-5\"}")).andRespond(withSuccess(CHAT, MediaType.APPLICATION_JSON));
            assertThat(ask(AiProvider.OPENAI, old)).isEqualTo("hi");
            server.verify();
            server.reset();
        }
    }

    @Test
    void aWrongModelNameIsReplacedButOtherBadRequestsAreNotRetried() {
        String chat = "https://openrouter.ai/api/v1/chat/completions";
        server.expect(requestTo(chat)).andRespond(withStatus(HttpStatus.BAD_REQUEST));
        replies("https://openrouter.ai/api/v1/key", "{}");
        server.expect(requestTo(chat)).andExpect(content().json("{\"model\":\"openrouter/auto\"}"))
                .andRespond(withSuccess(CHAT, MediaType.APPLICATION_JSON));
        assertThat(ask(AiProvider.OPENROUTER, "OpenRouter")).isEqualTo("hi");
        server.verify();
        server.reset();

        server.expect(requestTo(chat)).andRespond(withStatus(HttpStatus.BAD_REQUEST));
        replies("https://openrouter.ai/api/v1/key", "{}");
        assertThatThrownBy(() -> ask(AiProvider.OPENROUTER, "openrouter/auto")).isInstanceOf(RestClientResponseException.class);
        server.verify();
    }

    private static String models(String... ids) {
        return "{\"data\":[" + java.util.Arrays.stream(ids).map(i -> "{\"id\":\"" + i + "\"}")
                .collect(java.util.stream.Collectors.joining(",")) + "]}";
    }
}
