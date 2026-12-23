package com.mentorlens.submission;

import jakarta.annotation.PreDestroy;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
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
 * their ids to 4 workers through an unbounded in-memory list, one per student at a time. A sweep, at startup and then every
 * app.queue.sweep-ms, puts back unfinished rows that this list has lost. On shutdown the workers get
 * a short time to finish; everything else is left QUEUED for the next start.
 */
@Component
public class SubmissionQueue {

    private static final Logger log = LoggerFactory.getLogger(SubmissionQueue.class);

    private final SubmissionRepository submissions;
    private final SubmissionPipeline pipeline;
    private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    // ponytail: single instance; several instances need a lease column
    private final Set<UUID> inHand = ConcurrentHashMap.newKeySet(); // waiting for a worker, or on one
    private volatile boolean stopping;
    long stopWaitMs = 8_000; // under the 10 s a container usually gets before it is killed

    SubmissionQueue(SubmissionRepository submissions, SubmissionPipeline pipeline) {
        this.submissions = submissions;
        this.pipeline = pipeline;
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(Integer.MAX_VALUE);
        executor.setThreadNamePrefix("submission-");
        executor.initialize();
    }

    // One submission per student at a time. A student with a key in this map has one on (or queued for) a
    // worker; their later ones are parked in its deque, holding no thread. When that one ends, the next goes
    // to the back of the executor's queue, behind the other students. Parked ids stay in inHand, so the sweep
    // leaves them alone, and after a crash they are still QUEUED rows that the startup sweep picks up.
    private final Map<UUID, Deque<UUID>> students = new HashMap<>(); // guarded by itself

    public void enqueue(UUID id) {
        if (stopping) return; // the row is QUEUED; the next start picks it up
        UUID student;
        try {
            student = submissions.findOwner(id).getId(); // before inHand: a failure here must not strand the id
        } catch (RuntimeException e) {
            log.error("Could not queue submission {}; the sweep will try again", id, e);
            return;
        }
        if (!inHand.add(id)) return;
        synchronized (students) {
            Deque<UUID> parked = students.get(student);
            if (parked != null) {
                parked.add(id);
                return;
            }
            students.put(student, new ArrayDeque<>());
        }
        start(student, id);
    }

    private void start(UUID student, UUID id) {
        try {
            executor.execute(() -> {
                try {
                    run(id);
                } finally {
                    inHand.remove(id);
                    UUID next;
                    synchronized (students) {
                        next = students.get(student).poll();
                        if (next == null) students.remove(student);
                    }
                    if (next != null) start(student, next);
                }
            });
        } catch (Throwable e) { // no worker took it: forget this student, or their later ones park for ever
            synchronized (students) {
                inHand.remove(id);
                students.remove(student).forEach(inHand::remove);
            }
            if (!stopping) log.error("Could not start submission {}; the sweep will try again", id, e);
        }
    }

    // runs before the repository and the pipeline are destroyed, because this bean depends on them
    @PreDestroy
    void stop() {
        stopping = true;
        var pool = executor.getThreadPoolExecutor();
        pool.getQueue().clear(); // not started: still QUEUED
        pool.shutdown();
        try {
            // no interrupt: an interrupted AI call could be saved as a finished result without feedback
            if (pool.awaitTermination(stopWaitMs, TimeUnit.MILLISECONDS)) return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        inHand.forEach(this::putBack); // changes only the rows still RUNNING
    }

    private void putBack(UUID id) {
        try {
            submissions.requeue(id);
        } catch (RuntimeException e) {
            log.warn("Could not re-queue submission {}; the next start will", id);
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
                if (stopping || submissions.claim(id) != 1) {
                    return;
                }
                pipeline.process(id);
            } catch (Throwable e) { // an Error such as StackOverflowError must not leave the row RUNNING
                if (stopping) { // most likely caused by the shutdown, so not the student's failure
                    log.info("Submission {} stopped by shutdown; it will run again", id);
                    putBack(id);
                    return;
                }
                log.error("Submission {} failed", id, e);
                fail(id, e instanceof PipelineException ? e.getMessage() : "Processing failed unexpectedly");
            }
        }
    }

    private void fail(UUID id, String message) {
        try {
            submissions.findById(id).ifPresent(s -> {
                s.setStatus(SubmissionStatus.FAILED);
                s.setStage(null);
                s.setError(message);
                submissions.save(s);
            });
        } catch (Exception e) {
            log.error("Could not mark submission {} as FAILED", id, e);
        }
    }
}
