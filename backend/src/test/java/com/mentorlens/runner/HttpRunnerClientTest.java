package com.mentorlens.runner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

@ExtendWith(OutputCaptureExtension.class)
class HttpRunnerClientTest {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final HttpRunnerClient client = new HttpRunnerClient(builder.build(), "http://runner:8000");

    @Test
    void postsContractRequestAndReadsResponse() {
        server.expect(requestTo("http://runner:8000/run"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"language\":\"python\",\"code\":\"c\",\"inputText\":\"i\"}"))
                .andRespond(withSuccess("""
                        {"outcome":"NORMAL","output":[1,2],"stdout":"","error":null,
                         "steps":[{"step":1,"line":2,"event":"call","function":"f","variables":{"a":1}}]}""",
                        MediaType.APPLICATION_JSON));

        RunResult r = client.run("c", "i");

        assertThat(r.outcome()).isEqualTo("NORMAL");
        assertThat(r.output().toString()).isEqualTo("[1,2]");
        assertThat(r.steps()).hasSize(1);
        assertThat(r.steps().get(0).variables().get("a").asInt()).isEqualTo(1);
        server.verify();
    }

    @Test
    void missingStepsBecomeEmptyList() {
        server.expect(requestTo("http://runner:8000/run"))
                .andRespond(withSuccess("{\"outcome\":\"UNSUPPORTED\"}", MediaType.APPLICATION_JSON));
        assertThat(client.run("c", "i").steps()).isEmpty();
    }

    @Test
    void httpErrorThrows() {
        server.expect(requestTo("http://runner:8000/run")).andRespond(withServerError());
        assertThatThrownBy(() -> client.run("c", "i")).isInstanceOf(RuntimeException.class);
    }

    @Test
    void unreachableThrows() {
        server.expect(requestTo("http://runner:8000/run")).andRespond(withException(new IOException("refused")));
        assertThatThrownBy(() -> client.run("c", "i")).isInstanceOf(RuntimeException.class);
    }

    @Test
    void unknownOutcomeThrows() {
        server.expect(requestTo("http://runner:8000/run"))
                .andRespond(withSuccess("{\"outcome\":\"WEIRD\"}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.run("c", "i")).isInstanceOf(RuntimeException.class);
    }

    @Test
    void replyWithoutOutcomeThrows() {
        server.expect(requestTo("http://runner:8000/run"))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.run("c", "i")).isInstanceOf(RuntimeException.class);
    }

    private static String reply(String line) {
        return "{\"outcome\":\"NORMAL\",\"steps\":[{\"step\":1,\"line\":" + line
                + ",\"event\":\"call\",\"function\":\"f\",\"variables\":{}}]}";
    }

    @Test
    void unparsableReplyLogsParseFailureWithoutBody(CapturedOutput out) {
        for (String line : new String[] {"\"BODYSECRET\"", "null"}) {
            RestClient.Builder b = RestClient.builder();
            MockRestServiceServer s = MockRestServiceServer.bindTo(b).build();
            s.expect(requestTo("http://runner:8000/run")).andRespond(withSuccess(reply(line), MediaType.APPLICATION_JSON));
            assertThatThrownBy(() -> new HttpRunnerClient(b.build(), "http://runner:8000").run("c", "i"))
                    .isInstanceOf(RuntimeException.class)
                    .satisfies(e -> assertThat(e.toString() + e.getCause()).doesNotContain("BODYSECRET"));
        }
        assertThat(out.getAll()).contains("Runner reply could not be parsed")
                .doesNotContain("BODYSECRET").doesNotContain("Runner connection failed");
    }

    @Test
    void stepWithoutLineThrows() {
        server.expect(requestTo("http://runner:8000/run")).andRespond(withSuccess(
                "{\"outcome\":\"NORMAL\",\"steps\":[{\"step\":1,\"event\":\"call\"}]}", MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.run("c", "i")).isInstanceOf(RuntimeException.class);
    }

    @Test
    void connectionFailureLogsDistinctly(CapturedOutput out) {
        server.expect(requestTo("http://runner:8000/run")).andRespond(withException(new IOException("refused")));
        assertThatThrownBy(() -> client.run("c", "i")).isInstanceOf(RuntimeException.class);
        assertThat(out.getAll()).contains("Runner connection failed").doesNotContain("could not be parsed");
    }

    @Test
    void httpErrorBodyIsNotKeptInTheException() {
        server.expect(requestTo("http://runner:8000/run")).andRespond(withServerError().body("BODYSECRET"));
        assertThatThrownBy(() -> client.run("c", "i"))
                .satisfies(e -> assertThat(e.toString() + e.getCause()).doesNotContain("BODYSECRET"));
    }

    private RunResult runWith(String body) {
        server.reset();
        server.expect(requestTo("http://runner:8000/run"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        return client.run("c", "i");
    }

    @Test
    void wrongFieldIsNamedInTheLogWithoutItsValue(CapturedOutput out) {
        String step = "{\"step\":1,\"line\":2,\"event\":\"call\",\"function\":\"f\",\"variables\":{}}";
        String[][] cases = {
            {"[]", "reply must be a JSON object"},
            {"", "reply must be a JSON object"},
            {"{\"outcome\":\"NORMAL\",\"output\":BODYSECRET}", "not valid JSON at line 1"},
            {"{\"outcome\":\"NORMAL\"}", "output is required"},
            {"{\"outcome\":\"EXCEPTION\",\"error\":{}}", "error must be a string"},
            {"{\"outcome\":\"EXCEPTION\",\"stdout\":5}", "stdout must be a string"},
            {"{\"outcome\":\"EXCEPTION\",\"steps\":{}}", "steps must be an array"},
            {"{\"outcome\":\"EXCEPTION\",\"steps\":[null]}", "steps[0] must be an object"},
            {"{\"outcome\":\"EXCEPTION\",\"steps\":[" + step + "," + step.replace(":2,", ":2.5,") + "]}",
                "steps[1].line must be an integer"},
            {"{\"outcome\":\"EXCEPTION\",\"steps\":[" + step.replace(":1,", ":\"1\",") + "]}",
                "steps[0].step must be an integer"},
            {"{\"outcome\":\"EXCEPTION\",\"steps\":[" + step.replace("call", "BODYSECRET") + "]}",
                "steps[0].event must be one of"},
            {"{\"outcome\":\"EXCEPTION\",\"steps\":[" + step.replace("\"f\"", "null") + "]}",
                "steps[0].function must be a string"},
            {"{\"outcome\":\"EXCEPTION\",\"steps\":[" + step.replace("{}", "[]") + "]}",
                "steps[0].variables must be an object"},
        };
        for (String[] c : cases) {
            assertThatThrownBy(() -> runWith(c[0])).hasMessage("Runner reply could not be parsed").hasNoCause();
            assertThat(out.getAll()).contains(c[1]);
        }
        assertThat(out.getAll()).doesNotContain("BODYSECRET");
    }

    @Test
    void extraFieldsAreIgnoredAndSelfIsDropped() {
        RunResult r = runWith("""
                {"outcome":"NORMAL","output":null,"durationMs":3,
                 "steps":[{"step":1,"line":2,"event":"return","function":"f","extra":1,
                           "variables":{"self":"<Solution>","a":1}}]}""");

        assertThat(r.output().isNull()).isTrue();
        assertThat(r.steps().get(0).variables().toString()).isEqualTo("{\"a\":1}");
    }

    @Test
    void oversizedReplyThrows(CapturedOutput out) {
        String body = "{\"outcome\":\"EXCEPTION\",\"stdout\":\"" + "x".repeat(HttpRunnerClient.MAX_REPLY_BYTES) + "\"}";
        assertThatThrownBy(() -> runWith(body)).isInstanceOf(IllegalStateException.class);
        assertThat(out.getAll()).contains("reply is larger than");
    }

    @Test
    void slowReplyThrows(CapturedOutput out) {
        assertThatThrownBy(() -> HttpRunnerClient.read(new ByteArrayInputStream(new byte[1]), System.nanoTime() - 1))
                .isInstanceOf(IllegalStateException.class);
        assertThat(out.getAll()).contains("took too long");
    }
}
