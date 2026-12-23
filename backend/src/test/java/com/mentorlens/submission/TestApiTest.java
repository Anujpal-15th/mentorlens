package com.mentorlens.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mentorlens.ai.AiKey;
import com.mentorlens.ai.AiProvider;
import com.mentorlens.ai.AiProviders;
import com.mentorlens.ai.KeyCrypto;
import com.mentorlens.auth.User;
import com.mentorlens.auth.UserRepository;
import com.mentorlens.runner.RunResult;
import com.mentorlens.runner.RunnerClient;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.HttpClientErrorException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
class TestApiTest {
    private static final JsonMapper M = new JsonMapper();
    private static final String REPLY = "{\"question\":\"Double it.\",\"inputs\":[\"a = 0\",\"a = bad\",\"a = 2\"],"
            + "\"correctCode\":\"CORRECT\"}";

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired KeyCrypto crypto;
    @MockitoBean AiProviders providers;
    @MockitoBean RunnerClient runner;

    private String token;
    private String email;

    @BeforeEach
    void studentWithAKey() throws Exception {
        email = UUID.randomUUID() + "@x.com";
        String body = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"password123\",\"consent\":true}"))
                .andReturn().getResponse().getContentAsString();
        token = M.readTree(body).get("token").asString();
        User u = users.findByEmail(email).orElseThrow();
        u.setAiKey(AiProvider.OPENAI, "m1", crypto.encrypt("own-key-1234567", u.getId()), "4567");
        users.save(u);
        when(providers.complete(any(), any())).thenReturn(REPLY);
        runs("CORRECT", "a = 0", "NORMAL", "0");
        runs("CORRECT", "a = bad", "EXCEPTION", null);
        runs("CORRECT", "a = 2", "NORMAL", "4");
        runs("MINE", "a = 0", "NORMAL", "0");
        runs("MINE", "a = 2", "NORMAL", "5");
    }

    private void runs(String code, String input, String outcome, String output) {
        when(runner.run(code, input)).thenReturn(
                new RunResult(outcome, output == null ? null : M.readTree(output), "", null, List.of()));
    }

    private JsonNode ask(String extra, int expected) throws Exception {
        String body = mvc.perform(post("/api/tests").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"MINE\"" + extra + "}"))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("CORRECT"); // the solution must never reach the student here
        return M.readTree(body);
    }

    @Test
    void returnsATestTheCodeReallyFailsWithTheOutputOfARealRun() throws Exception {
        assertThat(ask("", 200)).isEqualTo(M.readTree(
                "{\"question\":\"Double it.\",\"inputText\":\"a = 2\",\"expectedText\":\"4\",\"fails\":true}"));
        verify(providers).complete(argThat(k -> k.provider() == AiProvider.OPENAI && k.model().equals("m1") && k.apiKey().equals("own-key-1234567")), contains("MINE"));
    }

    @Test
    void codeThatPassesEveryTestSaysSo() throws Exception {
        runs("MINE", "a = 2", "NORMAL", "4.0");
        JsonNode r = ask("", 200);
        assertThat(r.get("fails").asBoolean()).isFalse();
        assertThat(r.get("inputText").asString()).isEqualTo("a = 0");
    }

    @Test
    void theStudentsOwnQuestionAndInputAreUsed() throws Exception {
        runs("CORRECT", "a = 7", "NORMAL", "14");
        runs("MINE", "a = 7", "TIMED_OUT", null);
        JsonNode r = ask(",\"question\":\"My question\",\"inputText\":\" a = 7 \"", 200);
        assertThat(r.get("inputText").asString()).isEqualTo("a = 7");
        assertThat(r.get("expectedText").asString()).isEqualTo("14");
        assertThat(r.get("fails").asBoolean()).isTrue();
        verify(providers).complete(any(), contains("My question"));
    }

    @Test
    void problemsAreExplained() throws Exception {
        when(providers.complete(any(), any())).thenThrow(HttpClientErrorException.create(HttpStatus.UNAUTHORIZED, "x", null, null, null));
        assertThat(ask("", 503).get("error").asString()).contains("rejected your API key");
        org.mockito.Mockito.reset(providers);
        when(providers.complete(any(), any())).thenReturn("not json");
        assertThat(ask("", 503).get("error").asString()).contains("could not be used");
        when(providers.complete(any(), any())).thenReturn(REPLY);
        when(runner.run(any(), any())).thenThrow(new IllegalStateException("down"));
        assertThat(ask("", 503).get("error").asString()).contains("code runner");
        assertThat(ask("", 429).get("error").asString()).contains("Wait a minute"); // the fourth in a minute
    }

    @Test
    void withoutAnyKeyTheAiIsNotCalled() throws Exception {
        User u = users.findByEmail(email).orElseThrow();
        u.setAiKey(null, null, null, null);
        users.save(u);
        assertThat(ask("", 503).get("error").asString()).contains("Settings");
        verify(providers, never()).complete(any(), any());
    }

    @Test
    void needsALoginAndCode() throws Exception {
        mvc.perform(post("/api/tests").contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"x\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/tests").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\" \"}")).andExpect(status().isBadRequest());
    }
}
