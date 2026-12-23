package com.mentorlens.ai;

import com.mentorlens.runner.RunResult;
import java.util.Optional;

public interface AiClient {
    /** Empty when the AI is down, unconfigured, or its reply is invalid after one retry. */
    Optional<AiFeedback> review(String question, String code, String inputText, String expectedText, RunResult run);

    /**
     * The same review with a student's own provider and key instead of the server's.
     *
     * @throws AiCallException when the call to the provider fails, so the student can be told why
     */
    Optional<AiFeedback> review(String question, String code, String inputText, String expectedText, RunResult run,
                                AiKey key);

    /** False when only students with their own key can use the AI. */
    boolean hasServerKey();

    /** Works out the question and inputs to try. A null key means the server's key. Throws AiCallException. */
    Optional<AiTests> writeTests(String question, String code, AiKey key);
}
