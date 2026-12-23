package com.mentorlens.runner;

import com.mentorlens.compare.Step;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
public class HttpRunnerClient implements RunnerClient {
    private static final Logger log = LoggerFactory.getLogger(HttpRunnerClient.class);
    private static final String UNPARSABLE = "Runner reply could not be parsed";
    private static final Set<String> OUTCOMES = Set.of("NORMAL", "EXCEPTION", "TIMED_OUT", "TRUNCATED", "UNSUPPORTED");
    private static final Set<String> EVENTS = Set.of("call", "line", "return");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    static final int MAX_REPLY_BYTES = 5 * 1024 * 1024;
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final RestClient http;
    private final String url;

    @Autowired
    public HttpRunnerClient(@Value("${app.runner.url:http://localhost:8000}") String url) {
        this(timed(), url);
    }

    HttpRunnerClient(RestClient http, String url) {
        this.http = http;
        this.url = url;
    }

    private static RestClient timed() {
        var f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(Duration.ofSeconds(5));
        f.setReadTimeout(TIMEOUT);
        return RestClient.builder().requestFactory(f).build();
    }

    /** Logs and throws. The reason names the field, never its value: the reply holds student data. */
    private static IllegalStateException unparsable(String reason) {
        log.error("{}: {}", UNPARSABLE, reason);
        return new IllegalStateException(UNPARSABLE);
    }

    @Override
    public RunResult run(String code, String inputText) {
        byte[] body;
        try {
            body = http.post().uri(url + "/run")
                    .body(Map.of("language", "python", "code", code, "inputText", inputText))
                    .exchange((request, response) -> {
                        // closed here so that the client's own cleanup cannot keep reading an endless reply
                        try (InputStream in = response.getBody()) {
                            if (!response.getStatusCode().is2xxSuccessful()) {
                                int status = response.getStatusCode().value();
                                log.error("Runner returned HTTP {}", status);
                                throw new IllegalStateException("Runner returned HTTP " + status);
                            }
                            return read(in, System.nanoTime() + TIMEOUT.toNanos());
                        }
                    });
        } catch (RestClientException e) {
            log.error("Runner connection failed: {}", e.getMostSpecificCause().getClass().getSimpleName());
            throw e;
        }
        return parse(body);
    }

    /** The read timeout only limits each wait, so a reply that trickles in also needs a deadline and a size cap. */
    static byte[] read(InputStream in, long deadline) throws IOException {
        var out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        for (int n = in.read(chunk); n != -1; n = in.read(chunk)) {
            out.write(chunk, 0, n);
            if (out.size() > MAX_REPLY_BYTES) {
                throw unparsable("reply is larger than " + MAX_REPLY_BYTES + " bytes; send fewer steps or smaller values");
            }
            if (System.nanoTime() - deadline > 0) {
                throw unparsable("reply took too long to arrive");
            }
        }
        return out.toByteArray();
    }

    private static RunResult parse(byte[] body) {
        JsonNode reply;
        // the parser's exception is dropped, not chained: its message can quote the body, and the queue logs it
        try {
            reply = MAPPER.readTree(body);
        } catch (JacksonException e) {
            throw unparsable("not valid JSON at line " + e.getLocation().getLineNr() + ", column "
                    + e.getLocation().getColumnNr() + " (NaN and Infinity are not JSON)");
        }
        require(reply.isObject(), "reply must be a JSON object");
        String outcome = text(reply, "outcome", "outcome");
        require(outcome != null && OUTCOMES.contains(outcome), "outcome must be one of " + OUTCOMES);
        // without this a forgotten field would mark the student's answer wrong
        require(!"NORMAL".equals(outcome) || reply.has("output"), "output is required when outcome is NORMAL");
        JsonNode steps = reply.path("steps");
        require(steps.isArray() || steps.isNull() || steps.isMissingNode(), "steps must be an array");
        List<Step> parsed = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            parsed.add(step(steps.get(i), "steps[" + i + "]"));
        }
        return new RunResult(outcome, reply.get("output"), text(reply, "stdout", "stdout"),
                text(reply, "error", "error"), parsed);
    }

    private static Step step(JsonNode s, String at) {
        require(s.isObject(), at + " must be an object");
        String event = text(s, "event", at + ".event");
        require(event != null && EVENTS.contains(event), at + ".event must be one of " + EVENTS);
        String function = text(s, "function", at + ".function");
        require(function != null, at + ".function must be a string");
        require(s.path("variables").isObject(), at + ".variables must be an object");
        var variables = (ObjectNode) s.get("variables");
        if (variables.remove("self") != null) {
            log.warn("Runner sent {}.variables.self, which the contract forbids; dropped", at);
        }
        return new Step(integer(s, "step", at), integer(s, "line", at), event, function, variables);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) {
            throw unparsable(reason);
        }
    }

    /** Null when the field is absent or null. */
    private static String text(JsonNode parent, String field, String at) {
        JsonNode v = parent.path(field);
        require(v.isString() || v.isNull() || v.isMissingNode(), at + " must be a string");
        return v.isString() ? v.stringValue() : null;
    }

    private static int integer(JsonNode step, String field, String at) {
        JsonNode v = step.path(field);
        require(v.isIntegralNumber() && v.canConvertToInt(), at + "." + field + " must be an integer");
        return v.intValue();
    }
}
