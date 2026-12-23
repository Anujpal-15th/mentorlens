package com.mentorlens.submission;

import com.mentorlens.ai.AiCallException;
import com.mentorlens.ai.AiClient;
import com.mentorlens.ai.AiFeedback;
import com.mentorlens.ai.AiKey;
import com.mentorlens.ai.KeyCrypto;
import com.mentorlens.auth.User;
import com.mentorlens.compare.RunComparer;
import com.mentorlens.runner.RunResult;
import com.mentorlens.runner.RunnerClient;
import jakarta.persistence.EntityManager;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
    private final EntityManager entities;
    private final TransactionTemplate transaction;
    private final RunComparer comparer = new RunComparer();
    private int globalDailyLimit;

    SubmissionPipeline(SubmissionRepository submissions, RunnerClient runner, AiClient ai, KeyCrypto crypto,
                       EntityManager entities, PlatformTransactionManager transactions,
                       @Value("${app.ai.global-daily-limit:300}") int globalDailyLimit) {
        this.globalDailyLimit = globalDailyLimit;
        this.submissions = submissions;
        this.runner = runner;
        this.ai = ai;
        this.crypto = crypto;
        this.entities = entities;
        this.transaction = new TransactionTemplate(transactions);
    }

    public void process(UUID id) {
        Submission s = submissions.findById(id).orElseThrow();
        try {
            saveStage(s, "RUNNING_CODE");
            JsonNode expected = parseExpected(s.getFailingExpected());
            RunResult run = run(s.getCode(), s.getFailingInput());
            boolean passed = isCorrect(run, expected);
            ObjectNode result = realRun(run, passed, expected);
            boolean wantsAi = !passed && !"UNSUPPORTED".equals(run.outcome());
            result.put("ownKeyProblem", wantsAi ? explain(s, run, expected, result) : null);
            finish(s, result);
        } finally {
            saveStage(s, null); // does nothing after finish(); clears the stage when something above threw
        }
    }

    /**
     * Writes only the stage column, and only while the row is RUNNING, so it cannot undo another change.
     * The stage is also kept on the entity, because the later full saves write it too.
     */
    private void saveStage(Submission s, String stage) {
        s.setStage(stage);
        try {
            transaction.executeWithoutResult(tx -> entities
                    .createQuery("update Submission s set s.stage = :stage where s.id = :id"
                            + " and s.status = com.mentorlens.submission.SubmissionStatus.RUNNING")
                    .setParameter("stage", stage)
                    .setParameter("id", s.getId())
                    .executeUpdate());
        } catch (RuntimeException e) { // only a progress label: never fail the submission or hide the real error
            log.warn("Could not save the stage", e);
        }
    }

    private void finish(Submission s, ObjectNode result) {
        s.setResultJson(MAPPER.writeValueAsString(result));
        s.setStatus(SubmissionStatus.DONE);
        s.setStage(null);
        submissions.save(s);
    }

    /** Adds the AI fields to the result if there is a checked reply. Returns the problem with the student's key, or null. */
    private String explain(Submission s, RunResult run, JsonNode expected, ObjectNode result) {
        AiKey own = null;
        User owner = submissions.findOwner(s.getId());
        if (owner != null && owner.getAiKeyCipher() != null) {
            try {
                own = new AiKey(owner.getAiProvider(), owner.getAiModel(),
                        crypto.decrypt(owner.getAiKeyCipher(), owner.getId()), owner.getId());
            } catch (RuntimeException e) {
                log.warn("A saved AI key cannot be read; skipping the AI");
                return "UNREADABLE"; // never fall back to the server's key
            }
        }
        if (!underDailyLimit(s.getId(), own != null)) {
            return null;
        }
        saveStage(s, "WRITING_FEEDBACK");
        // saved before the call so a crash or a concurrent worker still sees this use
        s.setAiUsedAt(Instant.now());
        s.setOwnKey(own != null);
        submissions.save(s);
        Optional<AiFeedback> reply;
        try {
            reply = own == null
                    ? ai.review(s.getQuestion(), s.getCode(), s.getFailingInput(), s.getFailingExpected(), run)
                    : ai.review(s.getQuestion(), s.getCode(), s.getFailingInput(), s.getFailingExpected(), run, own);
        } catch (AiCallException e) { // only the own-key call throws
            if (!"UNAVAILABLE".equals(e.problem)) {
                s.setAiUsedAt(null); // the provider refused the key or had no credit: not a daily use
            }
            return e.problem;
        }
        reply.ifPresent(fb -> addIfChecked(s, fb, run, expected, result));
        return null;
    }

    /** Runs the AI's correct version: its reply is shown only if that version gives the expected answer. */
    private void addIfChecked(Submission s, AiFeedback fb, RunResult run, JsonNode expected, ObjectNode result) {
        RunResult correct = null;
        if (keepsMethod(s.getCode(), fb.correctCode())) {
            saveStage(s, "COMPARING");
            correct = tryRun(fb.correctCode(), s.getFailingInput());
        }
        if (correct == null || !isCorrect(correct, expected)) {
            result.put("noCheckedExplanation", true);
            return;
        }
        addFeedback(result, fb, run, correct);
        if (submissions.isExplanationOnly(s.getId())) { // pilot: no correct run or first difference
            result.putNull("correctTrace");
            result.putNull("firstDifference");
        }
        s.setCorrectCode(fb.correctCode());
        s.setHintsJson(MAPPER.writeValueAsString(fb.hints()));
        s.setHintLevel(1); // the result already shows hint 1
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

    // ponytail: check-then-call, so workers may overshoot the global limit by up to 3; a lock if cost matters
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
        return run.answered() && RunComparer.sameValue(expected, run.output());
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
        r.set("firstDifference", MAPPER.valueToTree(comparer.compare(run.steps(), correct.steps(),
                run.truncated(), correct.truncated()).orElse(null)));
        r.set("explanation", MAPPER.valueToTree(fb.explanation()));
        r.put("mistakeType", fb.mistakeType());
        r.set("complexity", MAPPER.valueToTree(fb.complexity()));
        if (!fb.issuesAllDropped()) { // otherwise score stays null: 100 would claim the code had no issues
            r.put("score", Score.score(fb.issues()));
        }
        r.set("hint", MAPPER.valueToTree(Map.of("level", 1, "text", fb.hints().get(0))));
    }
}
