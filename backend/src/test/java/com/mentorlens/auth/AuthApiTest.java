package com.mentorlens.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
class AuthApiTest {

    @Autowired MockMvc mvc;

    ResultActions call(String path, String email, String pw) throws Exception {
        return mvc.perform(post("/api/auth/" + path).contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"" + email + "\",\"password\":\"" + pw + "\",\"consent\":true}"));
    }

    ResultActions register(String body) throws Exception {
        return mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void registerRequiresConsent() throws Exception {
        register("{\"email\":\"c1@x.com\",\"password\":\"password123\"}")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
        register("{\"email\":\"c1@x.com\",\"password\":\"password123\",\"consent\":false}")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
        // the refused attempts did not create the account
        call("register", "c1@x.com", "password123").andExpect(status().isOk());
    }

    @Test
    void loginNeedsNoConsent() throws Exception {
        call("register", "c2@x.com", "password123").andExpect(status().isOk());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"c2@x.com\",\"password\":\"password123\"}")).andExpect(status().isOk());
    }

    @Test
    void registerThenLoginReturnsToken() throws Exception {
        call("register", "u1@x.com", "password123").andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
        call("login", "u1@x.com", "password123").andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void invalidEmailAndDuplicateReturn400() throws Exception {
        call("register", "nope", "password123").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
        call("register", "u2@x.com", "password123").andExpect(status().isOk());
        call("register", "U2@x.com", "password123").andExpect(status().isBadRequest());
    }

    @Test
    void emailCaseAndOuterSpacesDoNotMatterWhateverTheServerLocale() throws Exception {
        var before = java.util.Locale.getDefault();
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"));
        try {
            call("register", "  IRIS@X.com ", "password123").andExpect(status().isOk());
            call("login", "iris@x.com", "password123").andExpect(status().isOk());
            call("register", "iris@x.com", "password123").andExpect(status().isBadRequest());
        } finally {
            java.util.Locale.setDefault(before);
        }
    }

    @Test
    void shortPasswordAtLoginIs401NotValidationError() throws Exception {
        call("register", "u4@x.com", "password123").andExpect(status().isOk());
        call("login", "u4@x.com", "short").andExpect(status().isUnauthorized());
    }

    @Test
    void overlongEmailIs400() throws Exception {
        call("register", "a".repeat(250) + "@x.com", "password123").andExpect(status().isBadRequest());
    }

    @Test
    void tenFailedLoginsBlockThatEmailOnly() throws Exception {
        call("register", "t1@x.com", "password123").andExpect(status().isOk());
        call("register", "t2@x.com", "password123").andExpect(status().isOk());
        for (int i = 0; i < 10; i++) call("login", "t1@x.com", "wrongpass1").andExpect(status().isUnauthorized());
        call("login", "T1@x.com", "password123").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.error")
            .value("Too many failed attempts for this account. Wait 15 minutes and try again."));
        call("login", "t2@x.com", "password123").andExpect(status().isOk());
    }

    @Test
    void successfulLoginClearsTheFailureCount() throws Exception {
        call("register", "t3@x.com", "password123").andExpect(status().isOk());
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 9; i++) call("login", "t3@x.com", "wrongpass1").andExpect(status().isUnauthorized());
            call("login", "t3@x.com", "password123").andExpect(status().isOk());
        }
    }

    @Test
    void failedLoginsExpireAfterTheWindow() {
        long[] now = {0};
        var throttle = new AuthController.LoginThrottle(() -> now[0]);
        for (int i = 0; i < 10; i++) org.junit.jupiter.api.Assertions.assertTrue(throttle.tryAttempt("a"));
        now[0] = AuthController.LoginThrottle.WINDOW_MILLIS - 1;
        org.junit.jupiter.api.Assertions.assertFalse(throttle.tryAttempt("a"));
        now[0]++;
        org.junit.jupiter.api.Assertions.assertTrue(throttle.tryAttempt("a"));
    }

    @Test
    void badLoginIs401WithSameMessage() throws Exception {
        call("register", "u3@x.com", "password123").andExpect(status().isOk());
        String a = call("login", "u3@x.com", "wrongpass1").andExpect(status().isUnauthorized())
            .andReturn().getResponse().getContentAsString();
        String b = call("login", "ghost@x.com", "password123").andExpect(status().isUnauthorized())
            .andReturn().getResponse().getContentAsString();
        if (!a.equals(b)) throw new AssertionError(a + " vs " + b);
    }
}
