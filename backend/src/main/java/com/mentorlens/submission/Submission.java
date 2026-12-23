package com.mentorlens.submission;

import com.mentorlens.auth.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(indexes = {
    @Index(name = "idx_submission_user_created", columnList = "user_id, created_at"),
    @Index(name = "idx_submission_status_created", columnList = "status, created_at")})
public class Submission {
    @Id @GeneratedValue UUID id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) User user;
    @Column(nullable = false) String language;
    @Column(nullable = false, columnDefinition = "text") String question;
    @Column(nullable = false, columnDefinition = "text") String code;
    @Column(nullable = false, columnDefinition = "text") String failingInput;
    @Column(nullable = false, columnDefinition = "text") String failingExpected;
    @Enumerated(EnumType.STRING) @Column(nullable = false) SubmissionStatus status = SubmissionStatus.QUEUED;
    String stage; // while RUNNING: RUNNING_CODE, WRITING_FEEDBACK or COMPARING; null otherwise
    @Column(columnDefinition = "text") String resultJson;
    @Column(columnDefinition = "text") String hintsJson;
    @Column(columnDefinition = "text") String correctCode; // never returned to the student by GET
    Integer hintLevel; // hint level last shown; null means no checked AI reply (and old rows)
    Instant aiUsedAt; // set when this submission called the AI; drives the daily limit
    Boolean ownKey; // that call used the student's own key, so it is outside the global limit; null on old rows
    @Column(columnDefinition = "text") String error;
    @Column(nullable = false) Instant createdAt = Instant.now();

    protected Submission() {}

    Submission(User user, String language, String question, String code, String failingInput, String failingExpected) {
        this.user = user;
        this.language = language;
        this.question = question;
        this.code = code;
        this.failingInput = failingInput;
        this.failingExpected = failingExpected;
    }

    public UUID getId() { return id; }
    public SubmissionStatus getStatus() { return status; }
    public String getQuestion() { return question; }
    public String getCode() { return code; }
    public String getFailingInput() { return failingInput; }
    public String getFailingExpected() { return failingExpected; }
    public void setStatus(SubmissionStatus status) { this.status = status; }
    public void setStage(String stage) { this.stage = stage; }
    public void setResultJson(String resultJson) { this.resultJson = resultJson; }
    public void setHintsJson(String hintsJson) { this.hintsJson = hintsJson; }
    public void setCorrectCode(String correctCode) { this.correctCode = correctCode; }
    public void setHintLevel(Integer hintLevel) { this.hintLevel = hintLevel; }
    public void setAiUsedAt(Instant aiUsedAt) { this.aiUsedAt = aiUsedAt; }
    public void setOwnKey(boolean ownKey) { this.ownKey = ownKey; }
    public void setError(String error) { this.error = error; }
}
