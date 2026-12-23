package com.mentorlens.ai;

import com.mentorlens.compare.Step;
import com.mentorlens.runner.RunResult;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

@Component
public class LlmAiClient implements AiClient {
    static final int MAX_STEPS = 40;
    /** Cap on run-derived sections only; question, code and test text are never truncated. */
    static final int MAX_RUN_TEXT = 2000;
    private static final Logger log = LoggerFactory.getLogger(LlmAiClient.class);
    private static final String INSTRUCTIONS = load();

    private final AiProviders providers;
    private final AiKey server;

    @Autowired
    public LlmAiClient(AiProviders providers, @Value("${AI_API_KEY:}") String apiKey,
                       @Value("${app.ai.model:gemini-flash-latest}") String model) {
        this.providers = providers;
        this.server = new AiKey(AiProvider.GEMINI, model, apiKey);
        if (apiKey == null || apiKey.isBlank()) log.warn("AI_API_KEY is not set; only students with their own key get AI feedback");
    }

    @Override
    public Optional<AiFeedback> review(String question, String code, String inputText, String expectedText,
                                       RunResult run) {
        return review(question, code, inputText, expectedText, run, server);
    }

    @Override
    public Optional<AiFeedback> review(String question, String code, String inputText, String expectedText,
                                       RunResult run, AiKey key) {
        if (key.apiKey() == null || key.apiKey().isBlank()) {
            log.warn("AI_API_KEY is not set; AI feedback disabled");
            return Optional.empty();
        }
        // one retry, only on an invalid reply; an API failure returns empty at once
        try {
            String prompt = buildPrompt(question, code, inputText, expectedText, run);
            int lines = (int) code.lines().count();
            for (int attempt = 0; attempt < 2; attempt++) {
                Optional<AiFeedback> fb = AiFeedbackParser.parse(providers.complete(key, prompt), lines);
                if (fb.isPresent()) return fb;
            }
        } catch (RuntimeException e) {
            // never log the message, body, prompt or key
            String why = e instanceof RestClientResponseException r
                    ? "HTTP " + r.getStatusCode().value() : e.getClass().getSimpleName();
            log.warn("AI call failed ({}), {}", why, key);
            return Optional.empty();
        }
        log.warn("AI reply invalid after retry, {}", key);
        return Optional.empty();
    }

    /** Instructions first, then untrusted material only inside delimited data sections. */
    static String buildPrompt(String question, String code, String inputText, String expectedText, RunResult run) {
        StringBuilder sb = new StringBuilder(INSTRUCTIONS).append('\n');
        section(sb, "QUESTION", question, false);
        section(sb, "STUDENT_CODE", code, false);
        section(sb, "TEST_INPUT", inputText, false);
        section(sb, "EXPECTED_OUTPUT", expectedText, false);
        section(sb, "RUN_OUTCOME", run.outcome(), true);
        section(sb, "RUN_OUTPUT", String.valueOf(run.output()), true);
        section(sb, "RUN_ERROR", run.error(), true);
        List<Step> steps = run.steps() == null ? List.of() : run.steps();
        StringBuilder t = new StringBuilder();
        for (Step s : steps.subList(0, Math.min(steps.size(), MAX_STEPS))) {
            t.append(s.step()).append(" line ").append(s.line()).append(' ').append(s.event()).append(' ')
                    .append(s.variables()).append('\n');
        }
        if (steps.size() > MAX_STEPS) t.append("... ").append(steps.size() - MAX_STEPS).append(" more steps omitted\n");
        section(sb, "RUN_TRACE", t.toString(), true);
        return sb.toString();
    }

    private static void section(StringBuilder sb, String name, String text, boolean cap) {
        String s = text == null ? "" : text;
        if (cap && s.length() > MAX_RUN_TEXT) s = s.substring(0, MAX_RUN_TEXT) + "...[truncated]";
        // stop untrusted text from forging a delimiter
        s = s.replaceAll("<{3,}", "< < <").replaceAll(">{3,}", "> > >");
        sb.append("<<<").append(name).append(">>>\n").append(s).append("\n<<<END_").append(name).append(">>>\n");
    }

    private static String load() {
        try (var in = new ClassPathResource("prompts/feedback.txt").getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
