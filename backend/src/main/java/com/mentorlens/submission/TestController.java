package com.mentorlens.submission;

import com.mentorlens.NoNul;
import com.mentorlens.ai.AiCallException;
import com.mentorlens.ai.AiClient;
import com.mentorlens.ai.AiKey;
import com.mentorlens.ai.AiTests;
import com.mentorlens.ai.KeyCrypto;
import com.mentorlens.auth.FixedWindow;
import com.mentorlens.auth.User;
import com.mentorlens.auth.UserRepository;
import com.mentorlens.compare.RunComparer;
import com.mentorlens.runner.RunResult;
import com.mentorlens.runner.RunnerClient;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Fills in the question and a failing test from the student's code. The AI suggests the question, inputs and a
 * solution; the expected output always comes from running that solution, and the test is one the student's code
 * really fails when there is one. The solution itself is never returned.
 */
@RestController
class TestController {

    static final int PER_MINUTE = 3;
    static final int PER_DAY = 20;
    static final int SERVER_KEY_PER_DAY = 100; // across all students
    static final int MAX_INPUTS = 6;
    private static final long RUN_BUDGET_NS = 30_000_000_000L; // for trying inputs, after the AI's answer
    private static final int MAX_TEXT = 5000; // the same limit as a submission's fields
    private static final long DAY = 86_400_000;
    private static final JsonMapper MAPPER = new JsonMapper();

    record TestRequest(@NotBlank @NoNul @Size(max = 20000) String code, @NoNul @Size(max = 5000) String question,
                       @NoNul @Size(max = 5000) String inputText) {}

    private final UserRepository users;
    private final KeyCrypto crypto;
    private final AiClient ai;
    private final RunnerClient runner;
    // ponytail: in memory, so a restart resets the daily counts; count rows in the database if cost matters
    private final FixedWindow<UUID> minute = new FixedWindow<>(PER_MINUTE, 60_000, System::currentTimeMillis);
    private final FixedWindow<UUID> day = new FixedWindow<>(PER_DAY, DAY, System::currentTimeMillis);
    private final FixedWindow<String> serverKey = new FixedWindow<>(SERVER_KEY_PER_DAY, DAY, System::currentTimeMillis);

    TestController(UserRepository users, KeyCrypto crypto, AiClient ai, RunnerClient runner) {
        this.users = users;
        this.crypto = crypto;
        this.ai = ai;
        this.runner = runner;
    }

    @PostMapping("/api/tests")
    Map<String, Object> find(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody TestRequest r) {
        User u = users.findById(UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> error(HttpStatus.UNAUTHORIZED, "Missing or invalid token"));
        AiKey own = ownKey(u);
        if (own == null && !ai.hasServerKey()) {
            throw error(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI is not set up yet. Add your API key in Settings, or fill in the question and test yourself.");
        }
        if (!minute.allow(u.getId())) {
            throw error(HttpStatus.TOO_MANY_REQUESTS, "Too many tries. Wait a minute and try again.");
        }
        if (!day.allow(u.getId()) || own == null && !serverKey.allow("all")) {
            throw error(HttpStatus.TOO_MANY_REQUESTS,
                    "Today's limit for AI-written tests is used up. Fill in the question and test yourself.");
        }
        AiTests tests = write(r, own);
        boolean given = r.inputText() != null && !r.inputText().isBlank();
        return choose(r.code(), tests, given ? List.of(r.inputText().strip()) : tests.inputs());
    }

    private AiKey ownKey(User u) {
        if (u.getAiKeyCipher() == null) return null;
        try {
            return new AiKey(u.getAiProvider(), u.getAiModel(), crypto.decrypt(u.getAiKeyCipher(), u.getId()), u.getId());
        } catch (RuntimeException e) { // never fall back to the server's key
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "Your saved API key can no longer be read. Save it again in Settings.");
        }
    }

    private AiTests write(TestRequest r, AiKey own) {
        try {
            return ai.writeTests(r.question(), r.code(), own).orElseThrow(() -> error(HttpStatus.SERVICE_UNAVAILABLE,
                    "The AI sent an answer that could not be used. Try again, or fill in the question and test yourself."));
        } catch (AiCallException e) {
            String who = own == null ? "The AI service" : "Your AI provider";
            throw error(HttpStatus.SERVICE_UNAVAILABLE, switch (own == null ? "UNAVAILABLE" : e.problem) {
                case "REJECTED" -> "Your AI provider rejected your API key. Check it in Settings.";
                case "NO_CREDIT" -> "Your AI provider says the key is out of credit or over its limit.";
                default -> who + " could not be reached this time. Try again, or fill in the question and test yourself.";
            });
        }
    }

    /** The first input the student's code fails, else the first that works at all. */
    private Map<String, Object> choose(String code, AiTests tests, List<String> inputs) {
        Map<String, Object> passing = null;
        long stopAt = System.nanoTime() + RUN_BUDGET_NS;
        for (String input : inputs.subList(0, Math.min(inputs.size(), MAX_INPUTS))) {
            if (System.nanoTime() > stopAt) break; // the student is waiting
            if (input.length() > MAX_TEXT) continue;
            RunResult correct = run(tests.correctCode(), input);
            if (!correct.answered()) continue;
            String expected = MAPPER.writeValueAsString(correct.output());
            if (expected.length() > MAX_TEXT) continue;
            RunResult mine = run(code, input);
            if ("UNSUPPORTED".equals(mine.outcome())) {
                throw error(HttpStatus.UNPROCESSABLE_CONTENT, mine.error() == null ? "This code cannot be run yet." : mine.error());
            }
            boolean fails = !mine.answered() || !RunComparer.sameValue(mine.output(), correct.output());
            if (fails) return found(tests, input, expected, true);
            if (passing == null) passing = found(tests, input, expected, false);
        }
        if (passing != null) return passing;
        throw error(HttpStatus.UNPROCESSABLE_CONTENT, "The AI's test could not be run. Try again, or fill in the question and test yourself.");
    }

    private static Map<String, Object> found(AiTests tests, String input, String expected, boolean fails) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("question", tests.question().length() > MAX_TEXT ? tests.question().substring(0, MAX_TEXT) : tests.question());
        body.put("inputText", input);
        body.put("expectedText", expected);
        body.put("fails", fails);
        return body;
    }

    private RunResult run(String code, String input) {
        try {
            return runner.run(code, input);
        } catch (RuntimeException e) {
            throw error(HttpStatus.SERVICE_UNAVAILABLE, "The code runner is unavailable right now. Please try again later.");
        }
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}
