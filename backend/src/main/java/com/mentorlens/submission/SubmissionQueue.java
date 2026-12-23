package com.mentorlens.submission;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * The database is the queue: rows with status QUEUED, oldest first. This class only feeds
 * their ids to 4 workers through an unbounded in-memory list. A sweep, at startup and then every
 * app.queue.sweep-ms, puts back unfinished rows that this list has lost.
 */
@Component
public class SubmissionQueue {

    private static final Logger log = LoggerFactory.getLogger(SubmissionQueue.class);

    private final SubmissionRepository submissions;
    private final SubmissionPipeline pipeline;
    private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    // ponytail: single instance; several instances need a lease column
    private final Set<UUID> inHand = ConcurrentHashMap.newKeySet(); // waiting for a worker, or on one

    SubmissionQueue(SubmissionRepository submissions, SubmissionPipeline pipeline) {
        this.submissions = submissions;
        this.pipeline = pipeline;
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(Integer.MAX_VALUE);
        executor.setThreadNamePrefix("submission-");
        executor.initialize();
    }

    public void enqueue(UUID id) {
        if (inHand.add(id)) {
            executor.execute(() -> {
                try {
                    run(id);
                } finally {
                    inHand.remove(id);
                }
            });
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(fixedDelayString = "${app.queue.sweep-ms:60000}", initialDelayString = "${app.queue.sweep-ms:60000}")
    void requeueUnfinished() {
        var unfinished = EnumSet.of(SubmissionStatus.QUEUED, SubmissionStatus.RUNNING);
        for (Submission s : submissions.findByStatusInOrderByCreatedAtAsc(unfinished)) {
            if (inHand.contains(s.getId())) {
                continue;
            }
            if (s.getStatus() == SubmissionStatus.RUNNING) {
                submissions.requeue(s.getId()); // no worker has it: left over from a crash or a failed save
            }
            enqueue(s.getId());
        }
    }

    private void run(UUID id) {
        try (var mdc = MDC.putCloseable("submission", id.toString())) {
            try {
                if (submissions.claim(id) != 1) {
                    return;
                }
                pipeline.process(id);
            } catch (Throwable e) { // an Error such as StackOverflowError must not leave the row RUNNING
                log.error("Submission {} failed", id, e);
                fail(id, e instanceof PipelineException ? e.getMessage() : "Processing failed unexpectedly");
            }
        }
    }

    private void fail(UUID id, String message) {
        try {
            submissions.findById(id).ifPresent(s -> {
                s.setStatus(SubmissionStatus.FAILED);
                s.setError(message);
                submissions.save(s);
            });
        } catch (Exception e) {
            log.error("Could not mark submission {} as FAILED", id, e);
        }
    }
}
