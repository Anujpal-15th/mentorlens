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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

class AiProvidersTest {
    private static final String CHAT = "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"hi\"}}]}";

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final AiProviders providers = new AiProviders(builder.build());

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
}
