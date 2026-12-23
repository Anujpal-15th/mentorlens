package com.mentorlens.auth;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mentorlens.ai.AiProviders;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

// Own context: the shared limit must not be spent by, or spend, other tests' calls.
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:keytestlimit;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class KeyTestLimitTest {
    @Autowired MockMvc mvc;
    @MockitoBean AiProviders providers;

    private String studentWithKey() throws Exception {
        String body = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + UUID.randomUUID() + "@x.com\",\"password\":\"password123\",\"consent\":true}"))
                .andReturn().getResponse().getContentAsString();
        String auth = "Bearer " + new JsonMapper().readTree(body).get("token").asString();
        mvc.perform(put("/api/me/ai-key").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content("{\"provider\":\"GEMINI\",\"apiKey\":\"sk-test-1234567890\"}")).andExpect(status().isOk());
        return auth;
    }

    private void test(String auth, int expected) throws Exception {
        mvc.perform(post("/api/me/ai-key/test").header("Authorization", auth)).andExpect(status().is(expected));
    }

    @Test
    void thirtyFirstTestAcrossStudentsIs429() throws Exception {
        when(providers.pickModel(any(), any())).thenReturn("m1");
        when(providers.complete(any(), any())).thenReturn("ok");
        for (int s = 0; s < 6; s++) {
            String auth = studentWithKey();
            for (int i = 0; i < 5; i++) test(auth, 200);
        }
        test(studentWithKey(), 429);
        verify(providers, times(MeController.ALL_TESTS_PER_MINUTE)).complete(any(), any());
    }
}
