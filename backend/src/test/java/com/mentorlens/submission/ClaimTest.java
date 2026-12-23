package com.mentorlens.submission;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.verify;

import com.mentorlens.auth.User;
import com.mentorlens.auth.UserRepository;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest
class ClaimTest {

    @Autowired SubmissionRepository submissions;
    @Autowired UserRepository users;
    @Autowired SubmissionQueue queue;
    @MockitoBean SubmissionPipeline pipeline;

    @Test
    void enqueuedTwiceRunsPipelineOnce() throws Exception {
        User u = users.save(new User("claim@x.com", "hash"));
        Submission s = submissions.save(new Submission(u, "python", "q", "code", "in", "out"));

        queue.enqueue(s.getId());
        queue.enqueue(s.getId());

        verify(pipeline, after(1000).times(1)).process(s.getId());
        verify(pipeline, after(0).times(1)).process(any());
    }

    @Test
    void sweepSkipsTheRowAWorkerStillHas() throws Exception {
        User u = users.save(new User("sweep@x.com", "hash"));
        Submission s = new Submission(u, "python", "q", "code", "in", "out");
        s.setStatus(SubmissionStatus.RUNNING); // stuck: no worker has it
        submissions.save(s);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var logged = new AtomicReference<String>();
        doAnswer(call -> {
            logged.set(MDC.get("submission"));
            started.countDown();
            release.await(5, TimeUnit.SECONDS);
            return null;
        }).when(pipeline).process(s.getId());

        try {
            queue.requeueUnfinished();
            assertTrue(started.await(5, TimeUnit.SECONDS));
            queue.requeueUnfinished();

            verify(pipeline, after(1000).times(1)).process(s.getId());
            assertEquals(SubmissionStatus.RUNNING, submissions.findById(s.getId()).get().getStatus());
            assertEquals(s.getId().toString(), logged.get());
        } finally {
            release.countDown();
        }
    }
}
