package com.mentorlens.submission;

import com.mentorlens.NoNul;
import com.mentorlens.auth.User;
import com.mentorlens.auth.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/submissions")
class SubmissionController {

    static final int MAX_ACTIVE = 3;
    static final int MAX_PER_DAY = 100;

    record FailingTest(@NotBlank @NoNul @Size(max = 5000) String inputText,
                       @NotBlank @NoNul @Size(max = 5000) String expectedText) {}

    record SubmitRequest(
        @NotBlank @Pattern(regexp = "python", message = "must be python") String language,
        @NotBlank @NoNul @Size(max = 5000) String question,
        @NotBlank @NoNul @Size(max = 20000) String code,
        @NotNull @Valid FailingTest failingTest) {}

    private final SubmissionRepository submissions;
    private final UserRepository users;
    private final SubmissionQueue queue;
    private final ObjectMapper json;
    private final TransactionTemplate tx;

    SubmissionController(SubmissionRepository submissions, UserRepository users, SubmissionQueue queue,
                         ObjectMapper json, TransactionTemplate tx) {
        this.tx = tx;
        this.submissions = submissions;
        this.users = users;
        this.queue = queue;
        this.json = json;
    }

    @PostMapping
    ResponseEntity<Map<String, Object>> submit(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SubmitRequest r) {
        // committed before enqueue: a worker must be able to see the row
        Submission s = tx.execute(status -> {
            User user = users.findByIdForUpdate(UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing or invalid token"));
            if (submissions.countByUser_IdAndStatusIn(user.getId(),
                    EnumSet.of(SubmissionStatus.QUEUED, SubmissionStatus.RUNNING)) >= MAX_ACTIVE) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "You already have " + MAX_ACTIVE + " submissions in progress. Wait for one to finish.");
            }
            if (submissions.countByUser_IdAndCreatedAtGreaterThanEqual(user.getId(),
                    Instant.now().truncatedTo(ChronoUnit.DAYS)) >= MAX_PER_DAY) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "You have reached today's limit of " + MAX_PER_DAY + " submissions. Try again tomorrow.");
            }
            return submissions.save(new Submission(user, r.language(), r.question(), r.code(),
                r.failingTest().inputText(), r.failingTest().expectedText()));
        });
        queue.enqueue(s.getId());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("id", s.getId(), "status", "QUEUED"));
    }

    @GetMapping
    List<Map<String, Object>> list(@AuthenticationPrincipal Jwt jwt) {
        return submissions.findTop50ByUser_IdOrderByCreatedAtDesc(UUID.fromString(jwt.getSubject()))
            .stream().map(this::summary).toList();
    }

    /** One history row: never the code, the correct version or the error. */
    private Map<String, Object> summary(Submission s) {
        JsonNode result = s.status == SubmissionStatus.DONE && s.resultJson != null
            ? json.readTree(s.resultJson) : json.nullNode();
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", s.id);
        row.put("status", s.status);
        row.put("question", preview(s.question));
        row.put("createdAt", s.createdAt);
        row.put("passed", result.path("passed").isBoolean() ? result.path("passed").asBoolean() : null);
        row.put("score", number(result.path("score")));
        row.put("firstDifferenceLine", number(result.path("firstDifference").path("line")));
        row.put("hintLevel", s.hintLevel == null ? 0 : s.hintLevel);
        return row;
    }

    private static Integer number(JsonNode node) {
        return node.isNumber() ? node.intValue() : null;
    }

    private static String preview(String question) {
        String line = question.replaceAll("(?U)\\s+", " ").strip();
        if (line.length() <= 140) return line;
        return line.substring(0, Character.isHighSurrogate(line.charAt(139)) ? 139 : 140); // never half an emoji
    }

    @GetMapping("/{id}")
    Map<String, Object> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        Submission s = submissions.findByIdAndUser_Id(id, UUID.fromString(jwt.getSubject()))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Submission not found"));
        long position = s.status == SubmissionStatus.QUEUED
            ? submissions.countByStatusAndCreatedAtBefore(SubmissionStatus.QUEUED, s.createdAt) + 1 : 0;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", s.status);
        body.put("queuePosition", position);
        body.put("stage", s.status == SubmissionStatus.RUNNING ? s.stage : null);
        body.put("error", s.status == SubmissionStatus.FAILED ? s.error : null);
        body.put("result", s.status == SubmissionStatus.DONE && s.resultJson != null
            ? json.readTree(s.resultJson) : null);
        // The owner's own words, so the replay works in any browser.
        body.put("submitted", Map.of("code", s.code, "question", s.question,
            "inputText", s.failingInput, "expectedText", s.failingExpected));
        return body;
    }
}
