package com.mentorlens.ai;

import java.util.List;

/** The question the AI thinks the code answers, inputs to try, and a solution that is only trusted after running it. */
public record AiTests(String question, List<String> inputs, String correctCode) {}
