package com.mentorlens.compare;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import tools.jackson.databind.JsonNode;

public class RunComparer {
    private static final double TOLERANCE = 1e-5;

    /** JSON equality, except numbers may differ by TOLERANCE, at any depth. */
    public static boolean sameValue(JsonNode a, JsonNode b) {
        if (a.isNumber() && b.isNumber()) {
            if (a.isIntegralNumber() && b.isIntegralNumber()) {
                return a.bigIntegerValue().equals(b.bigIntegerValue()); // doubles would blur large integers
            }
            double x = a.asDouble(Double.NaN);
            double y = b.asDouble(Double.NaN);
            return x == y || Math.abs(x - y) <= TOLERANCE; // == covers infinities
        }
        if (a.isArray() && b.isArray()) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) {
                if (!sameValue(a.get(i), b.get(i))) return false;
            }
            return true;
        }
        if (a.isObject() && b.isObject()) {
            return a.size() == b.size()
                && a.propertyNames().stream().allMatch(n -> b.has(n) && sameValue(a.get(n), b.get(n)));
        }
        return a.equals(b);
    }

    /**
     * Finds the first place where a variable present in both runs gets a different value.
     *
     * <p>While both runs execute the same lines they are compared step by step (variables in name
     * order). Once the lines differ, step numbers no longer correspond (an extra line in one version
     * shifts every later step), so each shared variable's successive values are compared instead.
     * Values are compared with {@link #sameValue}. The reported line is the line of the previous step
     * in the same function call, since that line caused the change.
     *
     * <p>Returns empty if no difference can be pinned down, or if fewer than half the variable names
     * are shared (shared names divided by all distinct names across both runs), since the runs are
     * then not comparable. If one run stops short with no difference in values, returns the shorter
     * run's last step with a null variable and null values.
     *
     * @param yoursCut whether the end of your run was not recorded, so it says nothing about what is missing
     */
    public Optional<FirstDifference> compare(List<Step> yours, List<Step> correct, boolean yoursCut, boolean correctCut) {
        if (yours.isEmpty() || correct.isEmpty() || sharedRatio(yours, correct) < 0.5) {
            return Optional.empty();
        }
        Set<String> shared = new TreeSet<>(allNames(yours));
        shared.retainAll(allNames(correct)); // a variable that appears in only one run is not a difference
        int[] causes = causeLines(yours);
        int common = Math.min(yours.size(), correct.size());
        // ponytail: equal line numbers are taken to mean equal statements; comparing code would need both sources
        for (int i = 0; i < common && yours.get(i).line() == correct.get(i).line(); i++) {
            Step a = yours.get(i);
            Step b = correct.get(i);
            for (String name : shared) {
                if (names(a).contains(name) && names(b).contains(name)) {
                    JsonNode va = a.variables().get(name);
                    JsonNode vb = b.variables().get(name);
                    if (!sameValue(va, vb)) {
                        return Optional.of(new FirstDifference(a.step(), causes[i], name, va, vb, b.step()));
                    }
                }
            }
        }

        // ponytail: per-variable values miss a bug that only changes the order in which variables move
        Map<String, List<Change>> mine = changes(yours);
        Map<String, List<Change>> theirs = changes(correct);
        FirstDifference first = null;
        int firstAt = yours.size();
        boolean missing = false; // the correct run changed something more often than yours did
        for (String name : shared) {
            List<Change> a = mine.get(name);
            List<Change> b = theirs.get(name);
            int k = 0;
            while (k < a.size() && k < b.size() && sameValue(a.get(k).value(), b.get(k).value())) k++;
            missing |= k == a.size() && k < b.size();
            if (k == b.size() && correctCut) continue;
            if (k < a.size() && a.get(k).index() < firstAt) {
                firstAt = a.get(k).index();
                Change expected = b.get(Math.min(k, b.size() - 1)); // or where it stayed
                first = new FirstDifference(yours.get(firstAt).step(), causes[firstAt], name,
                        a.get(k).value(), expected.value(), correct.get(expected.index()).step());
            }
        }
        if (first != null || yoursCut || correctCut || yours.size() == correct.size()) {
            return Optional.ofNullable(first);
        }
        boolean yoursShorter = yours.size() < correct.size();
        Step last = (yoursShorter ? yours : correct).get(common - 1);
        // a longer run is not a difference by itself: the other version may just have fewer lines
        if ("return".equals(last.event()) && !(yoursShorter && missing)) {
            return Optional.empty();
        }
        return Optional.of(new FirstDifference(last.step(), last.line(), null, null, null, last.step()));
    }

    Optional<FirstDifference> compare(List<Step> yours, List<Step> correct) {
        return compare(yours, correct, false, false);
    }

    private record Change(int index, JsonNode value) {}

    /** For each variable, the values it takes over the run, without repeats. */
    private static Map<String, List<Change>> changes(List<Step> steps) {
        Map<String, List<Change>> out = new HashMap<>();
        Deque<Map<String, JsonNode>> frames = new ArrayDeque<>(); // so a return does not count as a change
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            if (frames.isEmpty() || "call".equals(s.event())) frames.push(new HashMap<>());
            for (String name : names(s)) {
                JsonNode value = s.variables().get(name);
                JsonNode before = frames.peek().put(name, value);
                if (before != null && sameValue(before, value)) continue;
                List<Change> list = out.computeIfAbsent(name, n -> new ArrayList<>());
                if (list.isEmpty() || !sameValue(list.get(list.size() - 1).value(), value)) list.add(new Change(i, value));
            }
            if ("return".equals(s.event())) frames.pop();
        }
        return out;
    }

    /**
     * For each step, the line that produced its values: the previous line run in the same function
     * call, or for a new call the line that made it. After a recursive call returns, that is the
     * caller's line, not the last line inside the callee.
     */
    private static int[] causeLines(List<Step> steps) {
        int[] causes = new int[steps.size()];
        Deque<Integer> frames = new ArrayDeque<>(); // last line run in each open call
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            boolean entering = frames.isEmpty() || "call".equals(s.event());
            causes[i] = !entering ? frames.pop() : i > 0 ? steps.get(i - 1).line() : s.line();
            if (!"return".equals(s.event())) frames.push(s.line());
        }
        return causes;
    }

    private static double sharedRatio(List<Step> yours, List<Step> correct) {
        Set<String> a = allNames(yours);
        Set<String> b = allNames(correct);
        Set<String> all = new HashSet<>(a);
        all.addAll(b);
        a.retainAll(b);
        return all.isEmpty() ? 0 : (double) a.size() / all.size();
    }

    private static Set<String> allNames(List<Step> steps) {
        Set<String> out = new HashSet<>();
        steps.forEach(s -> out.addAll(names(s)));
        return out;
    }

    private static Set<String> names(Step s) {
        return s.variables() == null ? Set.of() : new HashSet<>(s.variables().propertyNames());
    }
}
