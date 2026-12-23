package com.mentorlens.ai;

public enum AiProvider {
    GEMINI("gemini-flash-latest"), OPENAI(null), ANTHROPIC("claude-opus-5-6"), OPENROUTER(null);

    /** Null when the student must name a model. */
    public final String defaultModel;

    AiProvider(String defaultModel) {
        this.defaultModel = defaultModel;
    }
}
