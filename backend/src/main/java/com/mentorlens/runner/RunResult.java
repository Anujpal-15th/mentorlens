package com.mentorlens.runner;

import com.mentorlens.compare.Step;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** Runner response (docs/api-contract.md, "Backend to Runner"). */
public record RunResult(String outcome, JsonNode output, String stdout, String error, List<Step> steps) {
    /** The code ran to its end and gave an answer. TRUNCATED only means that not every step was kept. */
    public boolean answered() {
        return ("NORMAL".equals(outcome) || truncated()) && output != null;
    }

    public boolean truncated() {
        return "TRUNCATED".equals(outcome);
    }
}
