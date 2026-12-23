package com.mentorlens.ai;

/** A failed provider call, reduced to its class: it never carries the provider's message, body or the key. */
public class AiCallException extends RuntimeException {
    /** REJECTED, NO_CREDIT or UNAVAILABLE: the contract's ownKeyProblem values. */
    public final String problem;

    public AiCallException(String problem) {
        super(problem);
        this.problem = problem;
    }
}
