package com.mentorlens.submission;

import com.mentorlens.ai.AiClient;
import com.mentorlens.ai.AiFeedback;
import com.mentorlens.ai.AiKey;
import com.mentorlens.ai.KeyCrypto;
import com.mentorlens.auth.User;
import com.mentorlens.compare.RunComparer;
import com.mentorlens.runner.RunResult;
import com.mentorlens.runner.RunnerClient;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.json.JsonReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Runs the student's code, then checks any AI reply by running its correct version. */
@Component
public class SubmissionPipeline {
    static final int DAILY_AI_LIMIT = 20;
    private static final Logger log = LoggerFactory.getLogger(SubmissionPipeline.class);
    private static final double TOLERANCE = 1e-5;
    // the first def that is not a dunder such as __init__
    private static final Pattern METHOD = Pattern.compile("\\bdef\\s+(?!__)(\\w+)\\s*\\(", Pattern.UNICODE_CHARACTER_CLASS);
    private static final String RUNNER_DOWN = "The code runner is unavailable right now. Please try again later.";
    // trailing tokens: without this, "1 apple" would parse as the number 1. Single quotes: Python-style expected text.
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonReadFeature.ALLOW_SINGLE_QUOTES).build();
    // matches quoted strings first, so a True inside a string is left alone.
    // Possessive on purpose: a backtracking group overflows the stack at about 2000 quoted characters.
    private static final Pattern PYTHON_WORDS = Pattern.compile(
            "'[^'\\\\]*+(?:\\\\.[^'\\\\]*+)*+'|\"[^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+\"|\\b(True|False|None)\\b");

    private final SubmissionRepository submissions;
    private final RunnerClient runner;
    private final AiClient ai;
    private final KeyCrypto crypto;
    private final RunComparer comparer = new RunComparer();
    private int globalDailyLimit;

    SubmissionPipeline(SubmissionRepository submissions, RunnerClient runner, AiClient ai, KeyCrypto crypto,
                       @Value("${app.ai.global-daily-limit:300}") int globalDailyLimit) {
        this.globalDailyLimit = globalDailyLimit;
        this.submissions = submissions;
        this.runner = runner;
        this.ai = ai;
        this.crypto = crypto;
    }

    public void process(UUID id) {
        Submission s = submissions.findById(id).orElseThrow();
        String input = s.getFailingInput();
        JsonNode expected = parseExpected(s.getFailingExpected());
        RunResult run = run(s.getCode(), input);
        boolean passed = isCorrect(run, expected);
        ObjectNode result = realRun(run, passed, expected);

        boolean wantsAi = !passed && !"UNSUPPORTED".equals(run.outcome());
        AiKey own = wantsAi ? ownKey(id) : null;
        if (wantsAi && underDailyLimit(id, own != null)) {
            // saved before the call so a crash or a concurrent worker still sees this use
            s.setAiUsedAt(Instant.now());
            s.setOwnKey(own != null);
            submissions.save(s);
            Optional<AiFeedback> reply = own == null
                    ? ai.review(s.getQuestion(), s.getCode(), input, s.getFailingExpected(), run)
                    : ai.review(s.getQuestion(), s.getCode(), input, s.getFailingExpected(), run, own);
            if (reply.isPresent()) {
                AiFeedback fb = reply.get();
                RunResult correct = keepsMethod(s.getCode(), fb.correctCode())
                    ? tryRun(fb.correctCode(), input) : null;
                if (correct != null && isCorrect(correct, expected)) {
                    addFeedback(result, fb, run, correct);
                    if (submissions.isExplanationOnly(id)) { // pilot: no correct run or first difference
                        result.putNull("correctTrace");
                        result.putNull("firstDifference");
                    }
                    s.setCorrectCode(fb.correctCode());
                    s.setHintsJson(MAPPER.writeValueAsString(fb.hints()));
                    s.setHintLevel(1); // the result already shows hint 1
                } else {
                    result.put("noCheckedExplanation", true);
                }
            }
        }

        s.setResultJson(MAPPER.writeValueAsString(result));
        s.setStatus(SubmissionStatus.DONE);
        submissions.save(s);
    }

    private RunResult run(String code, String input) {
        try {
            return runner.run(code, input);
        } catch (RuntimeException e) {
            throw new PipelineException(RUNNER_DOWN, e);
        }
    }

    /** Null when the runner fails: the student's own result must survive a bad correct version. */
    private RunResult tryRun(String code, String input) {
        try {
            return run(code, input);
        } catch (PipelineException e) {
            return null;
        }
    }

    /** False when the correct version drops the student's method, for example to print the expected answer. */
    private static boolean keepsMethod(String studentCode, String correctCode) {
        // Any one of the student's own methods is enough; comment lines are ignored on both sides.
        java.util.Set<String> mine = methods(studentCode);
        return mine.isEmpty() || methods(correctCode).stream().anyMatch(mine::contains);
    }

    private static java.util.Set<String> methods(String code) {
        java.util.Set<String> names = new java.util.HashSet<>();
        Matcher m = METHOD.matcher(code.replaceAll("(?m)^\\s*#.*$", ""));
        while (m.find()) names.add(m.group(1));
        return names;
    }

    /** The student's saved key, or null to use the server's. */
    private AiKey ownKey(UUID id) {
        User u = submissions.findOwner(id);
        if (u.getAiKeyCipher() == null) return null;
        try {
            return new AiKey(u.getAiProvider(), u.getAiModel(), crypto.decrypt(u.getAiKeyCipher()));
        } catch (RuntimeException e) {
            log.warn("A saved AI key cannot be read; using the server key");
            return null;
        }
    }

    // ponytail: check-then-call, so concurrent workers may overshoot by up to 3; a lock if cost matters
    private boolean underDailyLimit(UUID id, boolean ownKey) {
        Instant today = Instant.now().truncatedTo(ChronoUnit.DAYS);
        return submissions.countAiUsesBySameStudent(id, today) < DAILY_AI_LIMIT
            && (ownKey || submissions.countServerKeyAiUses(today, id) < globalDailyLimit);
    }

    private static JsonNode parseExpected(String text) {
        try {
            JsonNode node = MAPPER.readTree(fromPython(text));
            return node.isMissingNode() ? MAPPER.getNodeFactory().stringNode(text.trim()) : node;
        } catch (JacksonException e) {
            return MAPPER.getNodeFactory().stringNode(text.trim());
        }
    }

    private static String fromPython(String text) {
        return PYTHON_WORDS.matcher(text).replaceAll(m -> Matcher.quoteReplacement(switch (String.valueOf(m.group(1))) {
            case "True" -> "true";
            case "False" -> "false";
            case "None" -> "null";
            default -> m.group();
        }));
    }

    private static boolean isCorrect(RunResult run, JsonNode expected) {
        return "NORMAL".equals(run.outcome()) && run.output() != null && sameValue(expected, run.output());
    }

    /** JSON equality, except numbers may differ by TOLERANCE, at any depth. */
    static boolean sameValue(JsonNode a, JsonNode b) {
        if (a.isNumber() && b.isNumber()) {
            if (a.isIntegralNumber() && b.isIntegralNumber()) {
                return a.bigIntegerValue().equals(b.bigIntegerValue()); // doubles would blur large integers
            }
            double x = a.asDouble(Double.NaN);
            double y = b.asDouble(Double.NaN);
            return x == y || Math.abs(x - y) <= TOLERANCE; // == covers infinities
        }
        if (a.isArray() && b.isArray()) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) {
                if (!sameValue(a.get(i), b.get(i))) return false;
            }
            return true;
        }
        if (a.isObject() && b.isObject()) {
            return a.size() == b.size()
                && a.propertyNames().stream().allMatch(n -> b.has(n) && sameValue(a.get(n), b.get(n)));
        }
        return a.equals(b);
    }

    /** All AI fields start null, which is the whole result when no checked reply is available. */
    private static ObjectNode realRun(RunResult run, boolean passed, JsonNode expected) {
        ObjectNode r = MAPPER.createObjectNode();
        r.put("outcome", run.outcome());
        r.put("error", run.error());
        r.put("passed", passed);
        r.set("actualOutput", MAPPER.valueToTree(run.output()));
        r.set("expectedOutput", expected);
        r.set("studentTrace", MAPPER.valueToTree(run.steps()));
        for (String field : new String[] {"correctTrace", "firstDifference", "explanation", "mistakeType",
                "complexity", "score", "hint"}) {
            r.putNull(field);
        }
        return r;
    }

    private void addFeedback(ObjectNode r, AiFeedback fb, RunResult run, RunResult correct) {
        r.set("correctTrace", MAPPER.valueToTree(correct.steps()));
        r.set("firstDifference", MAPPER.valueToTree(comparer.compare(run.steps(), correct.steps()).orElse(null)));
        r.set("explanation", MAPPER.valueToTree(fb.explanation()));
        r.put("mistakeType", fb.mistakeType());
        r.set("complexity", MAPPER.valueToTree(fb.complexity()));
        if (!fb.issuesAllDropped()) { // otherwise score stays null: 100 would claim the code had no issues
            r.put("score", Score.score(fb.issues()));
        }
        r.set("hint", MAPPER.valueToTree(Map.of("level", 1, "text", fb.hints().get(0))));
    }
}
