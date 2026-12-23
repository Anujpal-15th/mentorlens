package com.mentorlens.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mentorlens.ai.AiClient;
import com.mentorlens.ai.AiFeedback;
import com.mentorlens.auth.PilotGroup;
import com.mentorlens.auth.User;
import com.mentorlens.auth.UserRepository;
import com.mentorlens.compare.Step;
import com.mentorlens.runner.RunResult;
import com.mentorlens.runner.RunnerClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// Own database: rows other test contexts left behind must not reach these mocks at startup.
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:pipeline;DB_CLOSE_DELAY=-1")
class SubmissionPipelineTest {
    private static final JsonMapper M = new JsonMapper();
    private static final String STUDENT = "student code";
    private static final String CORRECT = "SECRET correct code";
    private static final String IN = "numbers = [2,7], target = 9";

    @Autowired SubmissionPipeline pipeline;
    @Autowired SubmissionRepository submissions;
    @Autowired UserRepository users;
    @Autowired SubmissionQueue queue;
    @MockitoBean RunnerClient runner;
    @MockitoBean AiClient ai;

    private User user;

    @BeforeEach
    void newStudent() {
        user = users.save(new User(UUID.randomUUID() + "@x.com", "hash"));
    }

    private static List<Step> steps(int left) {
        return List.of(new Step(1, 1, "call", "f", json("{\"left\":0}")),
                new Step(2, 2, "line", "f", json("{\"left\":" + left + "}")));
    }

    private static JsonNode json(String s) {
        return M.readTree(s);
    }

    private static RunResult run(String outcome, String output, List<Step> steps) {
        return new RunResult(outcome, json(output), "", null, steps);
    }

    private static AiFeedback feedback() {
        return new AiFeedback(CORRECT, new AiFeedback.Explanation("w", "wh", "y"),
                List.of("hint one", "hint two", "hint three"), new AiFeedback.Complexity("O(n)", "O(1)"),
                "wrong-pointer-moved",
                List.of(new AiFeedback.Issue(1, "bug", "m"), new AiFeedback.Issue(1, "style", "m")), false);
    }

    private Submission submit(String expected) {
        return submissions.save(new Submission(user, "python", "q", STUDENT, IN, expected));
    }

    private Submission process(String expected) {
        Submission s = submit(expected);
        pipeline.process(s.getId());
        return submissions.findById(s.getId()).orElseThrow();
    }

    private static JsonNode result(Submission s) {
        return M.readTree(s.resultJson);
    }

    private void studentFailsAndAiReplies() {
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "[]", steps(1)));
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.of(feedback()));
    }

    private static void assertNoAiFields(JsonNode r) {
        for (String f : List.of("explanation", "score", "hint", "mistakeType", "complexity", "correctTrace",
                "firstDifference")) {
            assertThat(r.has(f)).as(f + " present").isTrue();
            assertThat(r.get(f).isNull()).as(f + " null").isTrue();
        }
    }

    private static void assertNothingStored(Submission s) {
        assertThat(s.correctCode).isNull();
        assertThat(s.hintsJson).isNull();
    }

    @Test
    void passingCodeSkipsAi() {
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "[1,2]", steps(0)));

        Submission s = process("[1,2]");

        assertThat(s.getStatus()).isEqualTo(SubmissionStatus.DONE);
        assertThat(result(s).get("passed").asBoolean()).isTrue();
        assertThat(result(s).get("error").isNull()).isTrue();
        assertThat(result(s).get("studentTrace")).hasSize(2);
        assertNoAiFields(result(s));
        assertThat(s.aiUsedAt).isNull();
        verify(ai, never()).review(any(), any(), any(), any(), any());
    }

    @Test
    void expectedMatchesRegardlessOfSpacing() {
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "[1, 2]", steps(0)));
        assertThat(result(process("[1, 2]")).get("passed").asBoolean()).isTrue();
        assertThat(result(process("[1,2]")).get("passed").asBoolean()).isTrue();
        assertThat(result(process("  [ 1 ,2 ]\n")).get("passed").asBoolean()).isTrue();
    }

    @Test
    void expectedThatIsNotJsonIsPlainString() {
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "\"abc def\"", steps(0)));
        Submission s = process("abc def");
        assertThat(result(s).get("passed").asBoolean()).isTrue();
        assertThat(result(s).get("expectedOutput").asString()).isEqualTo("abc def");
    }

    private boolean passes(String output, String expected) {
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", output, steps(0)));
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        return result(process(expected)).get("passed").asBoolean();
    }

    @Test
    void pythonStyleExpectedMatches() {
        assertThat(passes("true", "True")).isTrue();
        assertThat(passes("false", "False")).isTrue();
        assertThat(passes("null", "None")).isTrue();
        assertThat(passes("[\"a\",\"b\"]", "['a','b']")).isTrue();
        assertThat(passes("{\"a\":null,\"b\":[true]}", "{'a': None, 'b': [True]}")).isTrue();
    }

    @Test
    void pythonWordsInsideStringsAreLeftAlone() {
        assertThat(passes("[\"True\"]", "['True']")).isTrue();
        assertThat(passes("\"None\"", "\"None\"")).isTrue();
        assertThat(passes("[true]", "['True']")).isFalse();
    }

    @Test
    void otherTextStaysPlainString() {
        assertThat(passes("1", "1 apple")).isFalse();
        assertThat(passes("true", "True story")).isFalse();
        assertThat(passes("\"True story\"", "True story")).isTrue();
        assertThat(passes("\"it's\"", "it's")).isTrue();
    }

    @Test
    void expectedWithTrailingTextIsPlainStringNotItsFirstToken() {
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "1", steps(0)));
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        Submission s = process("1 apple");
        assertThat(result(s).get("passed").asBoolean()).isFalse();
    }

    @Test
    void failingCodeGetsComparison() {
        studentFailsAndAiReplies();
        when(runner.run(CORRECT, IN)).thenReturn(run("NORMAL", "[1,2]", steps(0)));

        Submission s = process("[1,2]");
        JsonNode r = result(s);

        assertThat(s.getStatus()).isEqualTo(SubmissionStatus.DONE);
        assertThat(r.get("outcome").asString()).isEqualTo("NORMAL");
        assertThat(r.get("passed").asBoolean()).isFalse();
        assertThat(r.get("actualOutput").toString()).isEqualTo("[]");
        assertThat(r.get("expectedOutput").toString()).isEqualTo("[1,2]");
        assertThat(r.get("studentTrace").get(1).get("variables").get("left").asInt()).isEqualTo(1);
        assertThat(r.get("correctTrace").get(1).get("variables").get("left").asInt()).isEqualTo(0);
        assertThat(r.get("firstDifference").get("step").asInt()).isEqualTo(2);
        assertThat(r.get("firstDifference").get("variable").asString()).isEqualTo("left");
        assertThat(r.get("explanation").get("what").asString()).isEqualTo("w");
        assertThat(r.get("mistakeType").asString()).isEqualTo("wrong-pointer-moved");
        assertThat(r.get("complexity").get("time").asString()).isEqualTo("O(n)");
        assertThat(r.get("score").asInt()).isEqualTo(80);
        assertThat(r.get("hint").get("level").asInt()).isEqualTo(1);
        assertThat(r.get("hint").get("text").asString()).isEqualTo("hint one");
        assertThat(r.has("noCheckedExplanation")).isFalse();
    }

    private void explanationOnlyStudent() {
        user.setPilotGroup(PilotGroup.EXPLANATION_ONLY);
        user = users.save(user);
    }

    @Test
    void explanationOnlyUserGetsNullCorrectTrace() {
        explanationOnlyStudent();
        studentFailsAndAiReplies();
        when(runner.run(CORRECT, IN)).thenReturn(run("NORMAL", "[1,2]", steps(0)));

        JsonNode r = result(process("[1,2]"));

        assertThat(r.has("correctTrace")).isTrue();
        assertThat(r.get("correctTrace").isNull()).isTrue();
        assertThat(r.has("firstDifference")).isTrue();
        assertThat(r.get("firstDifference").isNull()).isTrue();
    }

    @Test
    void explanationOnlyUserStillGetsExplanation() {
        explanationOnlyStudent();
        studentFailsAndAiReplies();
        when(runner.run(CORRECT, IN)).thenReturn(run("NORMAL", "[1,2]", steps(0)));

        Submission s = process("[1,2]");
        JsonNode r = result(s);

        assertThat(r.get("studentTrace")).hasSize(2);
        assertThat(r.get("explanation").get("what").asString()).isEqualTo("w");
        assertThat(r.get("mistakeType").asString()).isEqualTo("wrong-pointer-moved");
        assertThat(r.get("complexity").get("time").asString()).isEqualTo("O(n)");
        assertThat(r.get("score").asInt()).isEqualTo(80);
        assertThat(r.get("hint").get("text").asString()).isEqualTo("hint one");
        assertThat(r.has("noCheckedExplanation")).isFalse();
        // hints and level 4 correct code are unchanged
        assertThat(s.correctCode).isEqualTo(CORRECT);
        assertThat(s.hintLevel).isEqualTo(1);
        assertThat(M.readTree(s.hintsJson)).hasSize(3);
    }

    @Test
    void explanationOnlyUserStillHasCorrectVersionChecked() {
        explanationOnlyStudent();
        studentFailsAndAiReplies();
        when(runner.run(CORRECT, IN)).thenReturn(run("NORMAL", "[9]", steps(0)));

        Submission s = process("[1,2]");

        verify(runner).run(CORRECT, IN);
        assertNoAiFields(result(s));
        assertThat(result(s).get("noCheckedExplanation").asBoolean()).isTrue();
        assertNothingStored(s);
    }

    @Test
    void stepBasedAndUnsetUsersKeepCorrectTrace() {
        user.setPilotGroup(PilotGroup.STEP_BASED);
        user = users.save(user);
        studentFailsAndAiReplies();
        when(runner.run(CORRECT, IN)).thenReturn(run("NORMAL", "[1,2]", steps(0)));

        assertThat(result(process("[1,2]")).get("correctTrace").isNull()).isFalse();
    }

    @Test
    void correctCodeAndLaterHintsAreStoredButNeverInResult() {
        studentFailsAndAiReplies();
        when(runner.run(CORRECT, IN)).thenReturn(run("NORMAL", "[1,2]", steps(0)));

        Submission s = process("[1,2]");

        assertThat(s.correctCode).isEqualTo(CORRECT);
        assertThat(M.readTree(s.hintsJson).toString()).isEqualTo("[\"hint one\",\"hint two\",\"hint three\"]");
        assertThat(s.resultJson).doesNotContain(CORRECT).doesNotContain("correctCode")
                .doesNotContain("hint two").doesNotContain("hint three");
    }

    @Test
    void aiReceivesTheRealRun() {
        RunResult real = run("EXCEPTION", "null", steps(1));
        when(runner.run(STUDENT, IN)).thenReturn(real);
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        process("[1,2]");

        verify(ai).review("q", STUDENT, IN, "[1,2]", real);
    }

    @Test
    void correctVersionFailingHidesWholeAiReply() {
        studentFailsAndAiReplies();
        when(runner.run(CORRECT, IN)).thenReturn(run("NORMAL", "[9]", steps(0)));

        Submission s = process("[1,2]");

        assertNoAiFields(result(s));
        assertThat(result(s).get("noCheckedExplanation").asBoolean()).isTrue();
        assertThat(result(s).get("actualOutput").toString()).isEqualTo("[]");
        assertNothingStored(s);
        assertThat(s.resultJson).doesNotContain(CORRECT);
    }

    @Test
    void correctVersionCrashingAlsoHidesAiReply() {
        studentFailsAndAiReplies();
        when(runner.run(CORRECT, IN)).thenReturn(run("EXCEPTION", "[1,2]", steps(0)));

        Submission s = process("[1,2]");

        assertNoAiFields(result(s));
        assertThat(result(s).get("noCheckedExplanation").asBoolean()).isTrue();
        assertNothingStored(s);
    }

    @Test
    void unmatchableRunsKeepCorrectTraceWithoutMarker() {
        studentFailsAndAiReplies();
        List<Step> other = List.of(new Step(1, 1, "call", "f", json("{\"x\":1,\"y\":2,\"z\":3}")));
        when(runner.run(CORRECT, IN)).thenReturn(run("NORMAL", "[1,2]", other));

        JsonNode r = result(process("[1,2]"));

        assertThat(r.get("firstDifference").isNull()).isTrue();
        assertThat(r.get("correctTrace")).hasSize(1);
        assertThat(r.get("score").asInt()).isEqualTo(80);
    }

    @Test
    void aiDownReturnsRealRunNullScore() {
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "[]", steps(1)));
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        Submission s = process("[1,2]");

        assertThat(s.getStatus()).isEqualTo(SubmissionStatus.DONE);
        assertNoAiFields(result(s));
        assertThat(result(s).has("noCheckedExplanation")).isFalse();
        assertThat(result(s).get("studentTrace")).hasSize(2);
        assertNothingStored(s);
        verify(runner, never()).run(eq(CORRECT), any());
    }

    @Test
    void crashIsDoneNotFailed() {
        when(runner.run(STUDENT, IN)).thenReturn(new RunResult("EXCEPTION", null, "", "boom", steps(1)));
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        Submission s = process("[1,2]");

        assertThat(s.getStatus()).isEqualTo(SubmissionStatus.DONE);
        assertThat(result(s).get("outcome").asString()).isEqualTo("EXCEPTION");
        assertThat(result(s).get("passed").asBoolean()).isFalse();
        assertThat(result(s).get("actualOutput").isNull()).isTrue();
        assertThat(result(s).get("error").asString()).isEqualTo("boom");
    }

    @Test
    void aLongRunWithTheRightAnswerPasses() {
        when(runner.run(STUDENT, IN)).thenReturn(run("TRUNCATED", "[1,2]", steps(1)));
        assertThat(result(process("[1,2]")).get("passed").asBoolean()).isTrue();
    }

    @Test
    void crashWithMatchingOutputIsNotPassed() {
        when(runner.run(STUDENT, IN)).thenReturn(run("TIMED_OUT", "[1,2]", steps(1)));
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.empty());
        assertThat(result(process("[1,2]")).get("passed").asBoolean()).isFalse();
    }

    @Test
    void unsupportedSkipsAi() {
        when(runner.run(STUDENT, IN)).thenReturn(new RunResult("UNSUPPORTED", null, "", null, List.of()));

        Submission s = process("[1,2]");

        assertThat(s.getStatus()).isEqualTo(SubmissionStatus.DONE);
        assertThat(result(s).get("outcome").asString()).isEqualTo("UNSUPPORTED");
        assertThat(result(s).get("passed").asBoolean()).isFalse();
        assertNoAiFields(result(s));
        verify(ai, never()).review(any(), any(), any(), any(), any());
    }

    private void usedAi(int times, Instant at) {
        for (int i = 0; i < times; i++) {
            Submission s = submit("[1,2]");
            s.setStatus(SubmissionStatus.DONE);
            s.setAiUsedAt(at);
            submissions.save(s);
        }
    }

    @Test
    void twentyFirstSubmissionTodaySkipsAi() {
        usedAi(20, Instant.now());
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "[]", steps(1)));

        Submission s = process("[1,2]");

        assertThat(s.getStatus()).isEqualTo(SubmissionStatus.DONE);
        assertNoAiFields(result(s));
        assertThat(result(s).has("noCheckedExplanation")).isFalse();
        assertThat(s.aiUsedAt).isNull();
        verify(ai, never()).review(any(), any(), any(), any(), any());
    }

    @Test
    void twentiethSubmissionStillGetsAiAndIsCounted() {
        usedAi(19, Instant.now());
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "[]", steps(1)));
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        Submission s = process("[1,2]");

        verify(ai).review(any(), any(), any(), any(), any());
        assertThat(s.aiUsedAt).isNotNull();
    }

    @Test
    void yesterdaysAndOtherStudentsUseDoNotCount() {
        usedAi(20, Instant.now().minus(Duration.ofDays(1)));
        User me = user;
        user = users.save(new User(UUID.randomUUID() + "@x.com", "hash"));
        usedAi(20, Instant.now());
        user = me;
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "[]", steps(1)));
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        process("[1,2]");

        verify(ai).review(any(), any(), any(), any(), any());
    }

    @Test
    void runnerDownMarksFailed() throws Exception {
        when(runner.run(STUDENT, IN)).thenThrow(new IllegalStateException("connection refused to secret-host"));
        Submission s = submit("[1,2]");

        queue.enqueue(s.getId());

        Submission done = awaitFinished(s.getId());
        assertThat(done.getStatus()).isEqualTo(SubmissionStatus.FAILED);
        assertThat(done.error).contains("runner").doesNotContain("secret-host");
    }

    @Test
    void runnerFailureKeepsCauseButCleanMessage() {
        IllegalStateException cause = new IllegalStateException("connection refused to secret-host");
        when(runner.run(STUDENT, IN)).thenThrow(cause);
        Submission s = submit("[1,2]");

        assertThatThrownBy(() -> pipeline.process(s.getId()))
                .isInstanceOf(PipelineException.class)
                .hasCause(cause)
                .message().doesNotContain("secret-host");
    }

    @Test
    void runnerDownOnCorrectVersionKeepsTheRealRun() {
        studentFailsAndAiReplies();
        when(runner.run(CORRECT, IN)).thenThrow(new IllegalStateException("down"));

        Submission s = process("[1,2]");

        assertThat(s.getStatus()).isEqualTo(SubmissionStatus.DONE);
        assertThat(s.error).isNull();
        assertThat(result(s).get("studentTrace")).hasSize(2);
        assertThat(result(s).get("actualOutput").toString()).isEqualTo("[]");
        assertNoAiFields(result(s));
        assertThat(result(s).get("noCheckedExplanation").asBoolean()).isTrue();
        assertNothingStored(s);
    }

    private static boolean same(String a, String b) {
        return com.mentorlens.compare.RunComparer.sameValue(json(a), json(b));
    }

    @Test
    void numbersWithinToleranceAreEqual() {
        assertThat(same("2", "2.00000")).isTrue();
        assertThat(same("0.3", "0.30000000000000004")).isTrue();
        assertThat(same("[1,2]", "[1,2.0]")).isTrue();
        assertThat(same("{\"a\":[1.000001]}", "{\"a\":[1]}")).isTrue();
        assertThat(same("1e999", "1e999")).isTrue();
    }

    @Test
    void differentValuesStayDifferent() {
        assertThat(same("1.0001", "1")).isFalse();
        assertThat(same("1", "true")).isFalse();
        assertThat(same("0", "false")).isFalse();
        assertThat(same("2", "\"2\"")).isFalse();
        assertThat(same("\"a\"", "\"A\"")).isFalse();
        assertThat(same("[1]", "[1,1]")).isFalse();
        assertThat(same("{\"a\":1}", "{\"b\":1}")).isFalse();
        assertThat(same("9007199254740993", "9007199254740992")).isFalse();
        assertThat(same("1e999", "1.5")).isFalse();
        assertThat(same("1" + "0".repeat(400), "1.5")).isFalse();
    }

    @Test
    void toleranceAppliesToTheRunOutput() {
        assertThat(passes("0.30000000000000004", "0.3")).isTrue();
    }

    private Submission processWithMethod(String correctCode) {
        String student = "class Solution:\n    def __init__(self):\n        pass\n    def twoSum(self, n, t):\n        return []";
        Submission s = submissions.save(new Submission(user, "python", "q", student, IN, "[1,2]"));
        when(runner.run(student, IN)).thenReturn(run("NORMAL", "[]", steps(1)));
        when(runner.run(correctCode, IN)).thenReturn(run("NORMAL", "[1,2]", steps(0)));
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.of(new AiFeedback(correctCode,
                new AiFeedback.Explanation("w", "wh", "y"), List.of("a", "b", "c"),
                new AiFeedback.Complexity("O(n)", "O(1)"), "t", List.of(), false)));
        pipeline.process(s.getId());
        return submissions.findById(s.getId()).orElseThrow();
    }

    @Test
    void correctVersionWithoutStudentsMethodIsNotChecked() {
        String hardcoded = "print([1,2])  # def twoSumX(";

        Submission s = processWithMethod(hardcoded);

        assertNoAiFields(result(s));
        assertThat(result(s).get("noCheckedExplanation").asBoolean()).isTrue();
        assertNothingStored(s);
        verify(runner, never()).run(hardcoded, IN);
    }

    @Test
    void methodNameInACommentDoesNotCount() {
        Submission s = processWithMethod("# def twoSum(self, n, t):\nclass Solution:\n    def other(self, n, t):\n        return [1,2]");

        assertThat(result(s).get("explanation").isNull()).isTrue();
    }

    @Test
    void correctVersionKeepingStudentsMethodIsUsed() {
        Submission s = processWithMethod("class Solution:\n    def twoSum (self, n, t):\n        return [1,2]");

        assertThat(result(s).get("explanation").isNull()).isFalse();
    }

    @Test
    void globalDailyLimitSkipsAiForEveryone() {
        User me = user;
        user = users.save(new User(UUID.randomUUID() + "@x.com", "hash"));
        usedAi(1, Instant.now());
        user = me; // this student has used none
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "[]", steps(1)));
        Object original = ReflectionTestUtils.getField(pipeline, "globalDailyLimit");
        assertThat(original).isEqualTo(300);
        ReflectionTestUtils.setField(pipeline, "globalDailyLimit", 1);
        try {
            Submission s = process("[1,2]");

            assertThat(s.getStatus()).isEqualTo(SubmissionStatus.DONE);
            assertNoAiFields(result(s));
            assertThat(s.aiUsedAt).isNull();
            verify(ai, never()).review(any(), any(), any(), any(), any());
        } finally {
            ReflectionTestUtils.setField(pipeline, "globalDailyLimit", original);
        }
    }

    @Test
    void longQuotedExpectedTextFinishes() throws Exception {
        for (String text : List.of("'" + "a".repeat(4998) + "'", "\"" + "\\n".repeat(2499) + "\"")) {
            when(runner.run(STUDENT, IN)).thenReturn(new RunResult("UNSUPPORTED", null, "", null, List.of()));
            Submission s = submit(text);
            queue.enqueue(s.getId());
            assertThat(awaitFinished(s.getId()).getStatus()).isEqualTo(SubmissionStatus.DONE);
        }
    }

    @Test
    void plainStringExpectedIsTrimmed() {
        assertThat(passes("\"abc\"", "abc ")).isTrue();
    }

    private void aiRepliesWith(boolean allDropped) {
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "[]", steps(1)));
        when(runner.run(CORRECT, IN)).thenReturn(run("NORMAL", "[1,2]", steps(0)));
        when(ai.review(any(), any(), any(), any(), any())).thenReturn(Optional.of(new AiFeedback(CORRECT,
                new AiFeedback.Explanation("w", "wh", "y"), List.of("a", "b", "c"),
                new AiFeedback.Complexity("O(n)", "O(1)"), "t", List.of(), allDropped)));
    }

    @Test
    void allReportedIssuesDroppedMeansNullScore() {
        aiRepliesWith(true);
        JsonNode r = result(process("[1,2]"));
        assertThat(r.get("score").isNull()).isTrue();
        assertThat(r.get("explanation").isNull()).isFalse();
    }

    @Test
    void emptyIssuesScoresFullMarks() {
        aiRepliesWith(false);
        assertThat(result(process("[1,2]")).get("score").asInt()).isEqualTo(100);
    }

    private Submission claimed() {
        Submission s = submit("[1,2]");
        submissions.claim(s.getId());
        return s;
    }

    private Submission stored(Submission s) {
        return submissions.findById(s.getId()).orElseThrow();
    }

    @Test
    void stageIsSavedBeforeEachSlowStepAndClearedAtTheEnd() {
        Submission s = claimed();
        List<String> seen = new java.util.ArrayList<>();
        when(runner.run(STUDENT, IN)).thenAnswer(i -> {
            seen.add(stored(s).stage);
            return run("NORMAL", "[]", steps(1));
        });
        when(ai.review(any(), any(), any(), any(), any())).thenAnswer(i -> {
            seen.add(stored(s).stage);
            return Optional.of(feedback());
        });
        when(runner.run(CORRECT, IN)).thenAnswer(i -> {
            seen.add(stored(s).stage);
            return run("NORMAL", "[1,2]", steps(0));
        });

        pipeline.process(s.getId());

        assertThat(seen).containsExactly("RUNNING_CODE", "WRITING_FEEDBACK", "COMPARING");
        assertThat(stored(s).getStatus()).isEqualTo(SubmissionStatus.DONE);
        assertThat(stored(s).stage).isNull();
    }

    @Test
    void stageIsClearedWhenProcessingThrows() {
        Submission s = claimed();
        when(runner.run(STUDENT, IN)).thenReturn(run("NORMAL", "[]", steps(1)));
        when(ai.review(any(), any(), any(), any(), any())).thenThrow(new StackOverflowError());

        assertThatThrownBy(() -> pipeline.process(s.getId())).isInstanceOf(StackOverflowError.class);

        assertThat(stored(s).stage).isNull();
        assertThat(stored(s).getStatus()).isEqualTo(SubmissionStatus.RUNNING); // the queue marks it FAILED
    }

    @Test
    void clearingTheStageLeavesARowFinishedElsewhereAlone() {
        Submission s = claimed();
        when(runner.run(STUDENT, IN)).thenAnswer(i -> {
            Submission other = stored(s);
            other.setStatus(SubmissionStatus.FAILED);
            other.setError("stopped");
            submissions.save(other);
            throw new IllegalStateException("down");
        });

        assertThatThrownBy(() -> pipeline.process(s.getId())).isInstanceOf(PipelineException.class);

        assertThat(stored(s).getStatus()).isEqualTo(SubmissionStatus.FAILED);
        assertThat(stored(s).error).isEqualTo("stopped");
    }

    private Submission awaitFinished(UUID id) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            Submission s = submissions.findById(id).orElseThrow();
            if (s.getStatus() == SubmissionStatus.DONE || s.getStatus() == SubmissionStatus.FAILED) {
                return s;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("submission did not finish");
    }
}
