package com.mentorlens.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mentorlens.ai.AiKey;
import com.mentorlens.ai.AiProvider;
import com.mentorlens.ai.AiProviders;
import com.mentorlens.ai.KeyCrypto;
import com.mentorlens.auth.User;
import com.mentorlens.auth.UserRepository;
import com.mentorlens.runner.RunResult;
import com.mentorlens.runner.RunnerClient;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

// The real AI client over a mocked provider step, with room for one server-key call a day.
@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:ownkey;DB_CLOSE_DELAY=-1",
        "app.ai.global-daily-limit=1", "AI_API_KEY=server-key-0000"})
class OwnKeyPipelineTest {
    @Autowired SubmissionPipeline pipeline;
    @Autowired SubmissionRepository submissions;
    @Autowired UserRepository users;
    @Autowired KeyCrypto crypto;
    @MockitoBean RunnerClient runner;
    @MockitoBean AiProviders providers;

    @BeforeEach
    void failingRun() {
        submissions.deleteAll();
        when(runner.run(any(), any()))
                .thenReturn(new RunResult("NORMAL", new JsonMapper().readTree("[]"), "", null, List.of()));
        when(providers.complete(any(), any())).thenReturn("not a usable reply");
    }

    private User student(boolean withKey) {
        User u = new User(UUID.randomUUID() + "@x.com", "hash");
        if (withKey) u.setAiKey(AiProvider.ANTHROPIC, "claude-opus-5-6", crypto.encrypt("own-key-1234567"), "4567");
        return users.save(u);
    }

    private Submission submission(User u) {
        return submissions.save(new Submission(u, "python", "q", "code", "in", "[1]"));
    }

    private Submission process(User u) {
        Submission s = submission(u);
        pipeline.process(s.getId());
        return submissions.findById(s.getId()).orElseThrow();
    }

    private List<AiKey> keysUsed() {
        var keys = ArgumentCaptor.forClass(AiKey.class);
        verify(providers, org.mockito.Mockito.atLeast(0)).complete(keys.capture(), any());
        return keys.getAllValues().stream().distinct().toList();
    }

    @Test
    void studentKeyIsUsedAndSkipsTheGlobalLimit() {
        process(student(false)); // uses up the server's one call
        assertThat(process(student(false)).aiUsedAt).isNull();

        assertThat(process(student(true)).aiUsedAt).isNotNull();

        assertThat(keysUsed()).containsExactly(
                new AiKey(AiProvider.GEMINI, "gemini-flash-latest", "server-key-0000"),
                new AiKey(AiProvider.ANTHROPIC, "claude-opus-5-6", "own-key-1234567"));
    }

    @Test
    void ownKeyUsesDoNotCountTowardTheGlobalLimit() {
        User own = student(true);
        process(own);
        process(own);
        assertThat(process(student(false)).aiUsedAt).isNotNull();
    }

    @Test
    void perStudentLimitStillApplies() {
        User own = student(true);
        for (int i = 0; i < SubmissionPipeline.DAILY_AI_LIMIT; i++) {
            Submission s = submission(own);
            s.setAiUsedAt(Instant.now());
            submissions.save(s);
        }
        assertThat(process(own).aiUsedAt).isNull();
        verify(providers, never()).complete(any(), any());
    }

    @Test
    void unreadableSavedKeyFallsBackToTheServerKey() {
        User u = student(false);
        u.setAiKey(AiProvider.OPENAI, "m", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", "xxxx");
        users.save(u);
        process(u);
        assertThat(keysUsed()).extracting(AiKey::provider).containsExactly(AiProvider.GEMINI);
    }
}
