package com.mentorlens.compare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

class RunComparerTest {

    static final ObjectMapper M = new ObjectMapper();
    final RunComparer comparer = new RunComparer();

    static List<Step> trace(String name) throws Exception {
        try (InputStream in = RunComparerTest.class.getResourceAsStream("/traces/" + name)) {
            return M.readValue(in, new TypeReference<List<Step>>() {});
        }
    }

    static Step step(int n, int line, String varsJson) {
        return new Step(n, line, "line", "f", M.readTree(varsJson));
    }

    @Test
    void sampleDiffersAtStep8Line9OnLeft() throws Exception {
        FirstDifference d = comparer.compare(trace("two_sum_wrong.json"), trace("two_sum_correct.json")).orElseThrow();
        assertEquals(8, d.step());
        assertEquals(9, d.line());
        assertEquals("left", d.variable());
        assertEquals(1, d.yours().asInt());
        assertEquals(0, d.correct().asInt());
    }

    @Test
    void identicalRunsEmpty() throws Exception {
        assertTrue(comparer.compare(trace("two_sum_correct.json"), trace("two_sum_correct.json")).isEmpty());
    }

    @Test
    void noSharedVariablesEmpty() {
        var a = List.of(step(1, 1, "{\"a\":1}"), step(2, 2, "{\"a\":2}"));
        var b = List.of(step(1, 1, "{\"b\":1}"), step(2, 2, "{\"b\":2}"));
        assertTrue(comparer.compare(a, b).isEmpty());
    }

    @Test
    void oneRunEndsEarlyReturnsLastStep() {
        var a = List.of(step(1, 1, "{\"x\":1}"), step(2, 2, "{\"x\":1}"));
        var b = List.of(step(1, 1, "{\"x\":1}"), step(2, 2, "{\"x\":1}"), step(3, 3, "{\"x\":1}"));
        FirstDifference d = comparer.compare(a, b).orElseThrow();
        assertEquals(2, d.step());
        assertEquals(2, d.line());
        assertNull(d.variable());
        assertNull(d.yours());
        assertNull(d.correct());
    }

    @Test
    void arrayValuesComparedAsJson() {
        var a = List.of(step(1, 1, "{\"x\":[1,2]}"), step(2, 2, "{\"x\":[1,2]}"));
        var b = List.of(step(1, 1, "{\"x\":[1,2]}"), step(2, 2, "{\"x\":[1,3]}"));
        FirstDifference d = comparer.compare(a, b).orElseThrow();
        assertEquals("x", d.variable());
        assertEquals("[1,3]", d.correct().toString());
    }

    @Test
    void variableOnlyInOneRunIsNotADifference() {
        var a = List.of(step(1, 1, "{\"x\":1}"), step(2, 2, "{\"x\":1,\"y\":5}"));
        var b = List.of(step(1, 1, "{\"x\":1}"), step(2, 2, "{\"x\":1}"));
        assertTrue(comparer.compare(a, b).isEmpty());
    }

    @Test
    void numbersWithinTheToleranceAreNotADifference() {
        var a = List.of(step(1, 1, "{\"x\":[1,0.3]}"), step(2, 2, "{\"x\":[1,0.30000000000000004]}"));
        var b = List.of(step(1, 1, "{\"x\":[1.0,0.3]}"), step(2, 2, "{\"x\":[1,0.3]}"));
        assertTrue(comparer.compare(a, b).isEmpty());
        var c = List.of(step(1, 1, "{\"x\":[1,0.3]}"), step(2, 2, "{\"x\":[1,0.31]}"));
        assertEquals("x", comparer.compare(a, c).orElseThrow().variable());
    }

    /** Each step is "line|variables", with "call|" or "return|" in front for those events. */
    static List<Step> run(String... steps) {
        List<Step> out = new ArrayList<>();
        for (String s : steps) {
            String[] p = s.split("\\|");
            out.add(new Step(out.size() + 1, Integer.parseInt(p[p.length - 2]),
                    p.length == 3 ? p[0] : "line", "f", M.readTree(p[p.length - 1])));
        }
        return out;
    }

    private void assertDifference(FirstDifference d, int step, int line, String variable, String yours, String correct) {
        assertEquals(step, d.step());
        assertEquals(line, d.line());
        assertEquals(variable, d.variable());
        assertEquals(yours, String.valueOf(d.yours()));
        assertEquals(correct, String.valueOf(d.correct()));
    }

    @Test
    void extraLineInTheCorrectRunIsNotADifference() {
        var yours = run("2|{}", "3|{\"t\":0}", "4|{\"t\":0,\"i\":0}", "3|{\"t\":5,\"i\":0}",
                "4|{\"t\":5,\"i\":1}", "return|3|{\"t\":7,\"i\":1}");
        var correct = run("2|{}", "3|{\"t\":0}", "4|{\"t\":0,\"n\":2}", "5|{\"t\":0,\"n\":2,\"i\":0}",
                "4|{\"t\":5,\"n\":2,\"i\":0}", "5|{\"t\":5,\"n\":2,\"i\":1}",
                "return|4|{\"t\":7,\"n\":2,\"i\":1}");
        assertTrue(comparer.compare(yours, correct).isEmpty());
    }

    @Test
    void wrongValueIsStillFoundAfterAnExtraLine() {
        var yours = run("2|{\"t\":0}", "3|{\"t\":0}", "4|{\"t\":-5}");
        var correct = run("2|{\"t\":0}", "9|{\"t\":0}", "3|{\"t\":0}", "4|{\"t\":5}");
        assertDifference(comparer.compare(yours, correct).orElseThrow(), 3, 3, "t", "-5", "5");
    }

    @Test
    void oneLoopRunTooMany() {
        var yours = run("2|{\"i\":0}", "3|{\"i\":0}", "2|{\"i\":0}", "3|{\"i\":1}", "4|{\"i\":1}");
        var correct = run("2|{\"i\":0}", "3|{\"i\":0}", "2|{\"i\":0}", "4|{\"i\":0}");
        assertDifference(comparer.compare(yours, correct).orElseThrow(), 4, 2, "i", "1", "0");
    }

    @Test
    void oneLoopRunTooFewReportsWhereYoursStopped() {
        var yours = run("2|{\"i\":0}", "3|{\"i\":0}", "return|4|{\"i\":0}");
        var correct = run("2|{\"i\":0}", "3|{\"i\":0}", "2|{\"i\":0}", "3|{\"i\":1}", "return|4|{\"i\":1}");
        assertDifference(comparer.compare(yours, correct).orElseThrow(), 3, 4, null, "null", "null");
    }

    @Test
    void afterARecursiveCallTheCallersLineIsBlamed() {
        var yours = run("call|1|{\"n\":1}", "2|{\"n\":1}", "call|1|{\"n\":0}", "return|5|{\"n\":0}",
                "3|{\"n\":1,\"r\":9}");
        var correct = run("call|1|{\"n\":1}", "2|{\"n\":1}", "call|1|{\"n\":0}", "return|5|{\"n\":0}",
                "3|{\"n\":1,\"r\":1}");
        // r only exists from step 5, set by the call on line 2
        assertDifference(comparer.compare(yours, correct).orElseThrow(), 5, 2, "r", "9", "1");
    }

    @Test
    void differenceOnlyInTheReturnValueIsEmpty() {
        var a = run("call|1|{\"x\":1}", "return|2|{\"x\":1}");
        var b = run("call|1|{\"x\":1}", "return|3|{\"x\":1}");
        assertTrue(comparer.compare(a, b).isEmpty());
    }

    @Test
    void listChangedInPlaceAndReorderedDictionary() {
        var yours = run("2|{\"a\":[2,1],\"m\":{\"x\":1,\"y\":2}}", "3|{\"a\":[2,2],\"m\":{\"y\":2,\"x\":1}}");
        var correct = run("2|{\"a\":[2,1],\"m\":{\"y\":2,\"x\":1}}", "3|{\"a\":[1,2],\"m\":{\"x\":1,\"y\":2}}");
        assertDifference(comparer.compare(yours, correct).orElseThrow(), 2, 2, "a", "[2,2]", "[1,2]");
    }

    @Test
    void theCorrectRunsStepIsReportedToo() {
        var yours = run("2|{\"t\":0}", "3|{\"t\":0}", "4|{\"t\":-5}");
        var correct = run("2|{\"t\":0}", "9|{\"t\":0}", "3|{\"t\":0}", "4|{\"t\":5}");
        assertEquals(4, comparer.compare(yours, correct).orElseThrow().correctStep());
    }

    @Test
    void whatAShortenedRunDidNotRecordIsNotADifference() {
        var yours = run("2|{\"i\":0}", "3|{\"i\":1}", "2|{\"i\":2}");
        var correct = run("2|{\"i\":0}", "9|{\"i\":0}", "3|{\"i\":1}");
        assertTrue(comparer.compare(yours, correct, true, true).isEmpty());
        assertTrue(comparer.compare(yours.subList(0, 2), correct, true, false).isEmpty());
    }
}
