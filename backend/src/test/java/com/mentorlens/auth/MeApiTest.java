package com.mentorlens.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mentorlens.ai.AiKey;
import com.mentorlens.ai.AiProvider;
import com.mentorlens.ai.AiProviders;
import com.mentorlens.ai.KeyCrypto;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.client.HttpClientErrorException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
class MeApiTest {
    private static final JsonMapper M = new JsonMapper();
    private static final String KEY = "sk-secret-value-a1b2";

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired KeyCrypto crypto;
    @MockitoBean AiProviders providers;

    private String email;
    private String token;

    @BeforeEach
    void register() throws Exception {
        email = "me-" + UUID.randomUUID() + "@x.com";
        String body = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"password123\",\"consent\":true}"))
                .andReturn().getResponse().getContentAsString();
        token = M.readTree(body).get("token").asString();
    }

    /** Runs the call as the student, checks the status, and checks that the key is nowhere in the response. */
    private JsonNode call(MockHttpServletRequestBuilder request, int expected) throws Exception {
        var res = mvc.perform(request.header("Authorization", "Bearer " + token))
                .andExpect(status().is(expected)).andReturn().getResponse();
        String body = res.getContentAsString();
        assertThat(body).doesNotContain(KEY).doesNotContain("sk-secret");
        return body.isEmpty() ? null : M.readTree(body);
    }

    private MockHttpServletRequestBuilder saving(String json) {
        return put("/api/me/ai-key").contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private static String keyJson(String provider, String model, String apiKey) {
        var o = M.createObjectNode().put("provider", provider).put("apiKey", apiKey);
        if (model != null) o.put("model", model);
        return o.toString();
    }

    private User stored() {
        return users.findByEmail(email).orElseThrow();
    }

    @Test
    void everyEndpointNeedsAToken() throws Exception {
        mvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
        mvc.perform(saving(keyJson("GEMINI", null, KEY))).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/me/ai-key")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/me/ai-key/test")).andExpect(status().isUnauthorized());
    }

    @Test
    void browserMayUsePutAndDelete() throws Exception {
        for (String m : new String[] {"PUT", "DELETE"}) {
            mvc.perform(options("/api/me/ai-key").header("Origin", "http://localhost:5173")
                    .header("Access-Control-Request-Method", m)).andExpect(status().isOk());
        }
    }

    @Test
    void savedKeyIsEncryptedAndShownOnlyAsAHint() throws Exception {
        JsonNode before = call(get("/api/me"), 200);
        assertThat(before.get("email").asString()).isEqualTo(email);
        assertThat(before.get("ai").isNull()).isTrue();

        String ai = "{\"provider\":\"ANTHROPIC\",\"model\":\"claude-opus-5-6\",\"hint\":\"a1b2\",\"readable\":true}";
        assertThat(call(saving(keyJson("ANTHROPIC", null, KEY)), 200)).isEqualTo(M.readTree(ai));
        assertThat(call(get("/api/me"), 200).get("ai")).isEqualTo(M.readTree(ai));
        assertThat(stored().aiKeyCipher).doesNotContain("sk-secret");
        assertThat(crypto.decrypt(stored().aiKeyCipher, stored().id)).isEqualTo(KEY);
    }

    @Test
    void modelDefaultsForGeminiAndIsKeptWhenGiven() throws Exception {
        assertThat(call(saving(keyJson("GEMINI", "", KEY)), 200).get("model").asString()).isEqualTo("gemini-flash-latest");
        assertThat(call(saving(keyJson("OPENROUTER", "vendor/model:free", KEY)), 200).get("model").asString())
                .isEqualTo("vendor/model:free");
    }

    @Test
    void invalidInputIs400AndNothingIsSaved() throws Exception {
        for (String bad : new String[] {
                keyJson("MISTRAL", "m", KEY), keyJson("gemini", null, KEY), "{\"apiKey\":\"" + KEY + "\"}",
                "{\"provider\":\"GEMINI\"}", keyJson("GEMINI", null, "short"),
                keyJson("GEMINI", null, "sk-secret with space"), keyJson("GEMINI", null, KEY + "\n"),
                keyJson("GEMINI", null, "sk-secret" + "x".repeat(300)), keyJson("GEMINI", "bad model", KEY),
                keyJson("GEMINI", "m".repeat(101), KEY), keyJson("OPENAI", null, KEY),
                keyJson("OPENROUTER", "", KEY), "not json " + KEY}) {
            assertThat(call(saving(bad), 400).get("error").asString()).isNotBlank();
        }
        assertThat(stored().aiKeyCipher).isNull();
    }

    private static final String NO_REUSE = "apiKey is required: there is no readable saved key for this provider";

    @Test
    void modelCanBeChangedWithoutSendingTheKeyAgain() throws Exception {
        call(saving(keyJson("OPENAI", "m1", KEY)), 200);
        String cipher = stored().aiKeyCipher;

        assertThat(call(saving("{\"provider\":\"OPENAI\",\"model\":\"m2\"}"), 200)).isEqualTo(
                M.readTree("{\"provider\":\"OPENAI\",\"model\":\"m2\",\"hint\":\"a1b2\",\"readable\":true}"));
        assertThat(stored().aiKeyCipher).isEqualTo(cipher);
    }

    @Test
    void savedKeyIsNotReusedForAnotherProviderOrWhenUnreadable() throws Exception {
        String geminiOnly = "{\"provider\":\"GEMINI\"}";
        assertThat(call(saving(geminiOnly), 400).get("error").asString()).isEqualTo(NO_REUSE);

        call(saving(keyJson("OPENAI", "m1", KEY)), 200);
        assertThat(call(saving(geminiOnly), 400).get("error").asString()).isEqualTo(NO_REUSE);
        assertThat(stored().aiProvider).isEqualTo(AiProvider.OPENAI);

        breakStoredKey();
        assertThat(call(saving("{\"provider\":\"OPENAI\",\"model\":\"m2\"}"), 400).get("error").asString())
                .isEqualTo(NO_REUSE);
        assertThat(stored().aiModel).isEqualTo("m");
    }

    @Test
    void deleteRemovesEverything() throws Exception {
        call(saving(keyJson("GEMINI", null, KEY)), 200);
        assertThat(call(delete("/api/me/ai-key"), 204)).isNull();
        assertThat(call(get("/api/me"), 200).get("ai").isNull()).isTrue();
        User u = stored();
        assertThat(new Object[] {u.aiProvider, u.aiModel, u.aiKeyCipher, u.aiKeyHint}).containsOnlyNulls();
    }

    @Test
    void testUsesTheSavedKey() throws Exception {
        call(saving(keyJson("OPENAI", "m1", KEY)), 200);
        when(providers.complete(any(), any())).thenReturn("{\"ok\": true}");

        assertThat(call(post("/api/me/ai-key/test"), 200)).isEqualTo(M.readTree("{\"ok\":true}"));

        var used = ArgumentCaptor.forClass(AiKey.class);
        verify(providers).complete(used.capture(), any());
        assertThat(used.getValue()).isEqualTo(new AiKey(AiProvider.OPENAI, "m1", KEY));
        assertThat(used.getValue().toString()).doesNotContain(KEY);
    }

    @Test
    void testReportsTheStatusButNotTheProvidersBody() throws Exception {
        call(saving(keyJson("GEMINI", null, KEY)), 200);
        when(providers.complete(any(), any())).thenThrow(HttpClientErrorException.create(HttpStatus.UNAUTHORIZED,
                "Incorrect key " + KEY, null, ("bad " + KEY).getBytes(), null));

        JsonNode r = call(post("/api/me/ai-key/test"), 200);

        assertThat(r.get("ok").asBoolean()).isFalse();
        assertThat(r.get("message").asString()).isEqualTo("HTTP 401: the key was rejected");
    }

    /** A saved key that no longer decrypts, as after a secret change. */
    private void breakStoredKey() {
        User u = stored();
        u.setAiKey(AiProvider.OPENAI, "m", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", "a1b2");
        users.save(u);
    }

    @Test
    void unreadableKeyIsReportedByMe() throws Exception {
        call(saving(keyJson("OPENAI", "m", KEY)), 200);
        assertThat(call(get("/api/me"), 200).get("ai").get("readable").asBoolean()).isTrue();
        breakStoredKey();
        assertThat(call(get("/api/me"), 200).get("ai").get("readable").asBoolean()).isFalse();
    }

    @Test
    void testingAnUnreadableKeyNeverCallsTheProvider() throws Exception {
        breakStoredKey();

        JsonNode r = call(post("/api/me/ai-key/test"), 200);

        assertThat(r.get("message").asString()).isEqualTo("The saved key can no longer be read. Save it again.");
        verify(providers, never()).complete(any(), any());
    }

    @Test
    void testReportsAProviderExceptionWithoutItsMessage() throws Exception {
        call(saving(keyJson("GEMINI", null, KEY)), 200);
        when(providers.complete(any(), any())).thenThrow(new IllegalStateException("boom " + KEY));

        assertThat(call(post("/api/me/ai-key/test"), 200)).isEqualTo(
                M.readTree("{\"ok\":false,\"message\":\"Could not reach the provider or read its reply\"}"));
    }

    @Test
    void testReportsABlankReply() throws Exception {
        call(saving(keyJson("GEMINI", null, KEY)), 200);
        when(providers.complete(any(), any())).thenReturn("  ");

        assertThat(call(post("/api/me/ai-key/test"), 200))
                .isEqualTo(M.readTree("{\"ok\":false,\"message\":\"The provider sent an empty reply\"}"));
    }

    @Test
    void testWithoutASavedKeyIs400() throws Exception {
        call(post("/api/me/ai-key/test"), 400);
        verify(providers, never()).complete(any(), any());
    }

    @Test
    void sixthTestInAMinuteIs429() throws Exception {
        call(saving(keyJson("GEMINI", null, KEY)), 200);
        when(providers.complete(any(), any())).thenReturn("ok");
        for (int i = 0; i < 5; i++) call(post("/api/me/ai-key/test"), 200);
        assertThat(call(post("/api/me/ai-key/test"), 429).get("error").asString()).isNotBlank();
    }
}
