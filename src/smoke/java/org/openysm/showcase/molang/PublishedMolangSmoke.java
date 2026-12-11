package org.openysm.showcase.molang;

import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import org.openysm.showcase.client.animation.molang.ShowcaseStateValues;
import org.openysm.showcase.client.animation.molang.struct.RoamingStruct;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.geckolib3.core.molang.value.MolangValue;
import org.openysm.showcase.molang.parser.MolangParser;
import org.openysm.showcase.molang.parser.ParseException;
import org.openysm.showcase.molang.runtime.ExpressionEvaluatorImpl;
import org.openysm.showcase.molang.runtime.Function;
import org.openysm.showcase.molang.runtime.Int2FloatOpenHashMapStruct;
import org.openysm.showcase.molang.runtime.Variable;
import org.openysm.showcase.molang.runtime.binding.ObjectBinding;
import org.openysm.showcase.molang.runtime.binding.StandardBindings;

public final class PublishedMolangSmoke {
    public static void main(String[] args) throws Exception {
        Function tick = (ctx, values) -> {
            if (!ctx.restricted() || !ctx.isPublishedRoot()) throw new AssertionError("Lost published script provenance");
            return 5;
        };
        Function child = (ctx, values) -> {
            var evaluator = ((ExpressionEvaluatorImpl<?>) ctx).createChild(new Object());
            if (!evaluator.restricted() || evaluator.isPublishedRoot()) throw new AssertionError("Lost arrow provenance");
            return evaluator.eval(values.getExpression(0));
        };
        ObjectBinding bindings = key -> switch (key) {
            case "loop" -> StandardBindings.LOOP_FUNC;
            case "tick" -> tick;
            case "child" -> child;
            default -> null;
        };
        var evaluator = new ExpressionEvaluatorImpl<>(new Object());
        require(published("return 'literal//comment/*text*/';", bindings).evalSafe(evaluator).toString()
                .equals("literal//comment/*text*/"), "literal characters");
        require(published("loop(3, { tick(); }); return tick() + 2;", bindings).evalAsFloat(evaluator) == 7, "normal loop");
        expectParseLimit("(".repeat(90) + "1" + ")".repeat(90), bindings);
        expectParseLimit("1 + ".repeat(90) + "1", bindings);
        // Generated model expressions can carry large flat data tables. The same tree
        // depth, per-execution quota and side-effect rules still govern evaluation.
        String longSource = "0000000;".repeat(26_000) + "return 9;";
        require(MolangParser.parsePublishedExpressions(longSource, bindings).size() == 26_001,
                "long flat model code compiles within its token allowance");
        require(published("return 9;" + longSource, bindings).evalAsFloat(evaluator) == 9,
                "long model script returns through the ordinary evaluator");
        String tokenBoundary = "1;".repeat(32_768);
        require(MolangParser.parsePublishedExpressions(tokenBoundary, bindings).size() == 32_768,
                "the end marker does not consume the token allowance");
        expectParseLimit(tokenBoundary + "1", bindings);
        expectParseLimit(" ".repeat(MolangParser.MAX_PUBLISHED_CHARS + 1), bindings);
        require(published("loop(1024, { child(loop(1024, {})); }); return 7;", bindings).evalAsFloat(evaluator) == 0,
                "nested loop and child share execution budget");
        require(!evaluator.restricted() && !evaluator.isPublishedRoot(), "budget cleared after failure");
        require(published("return 9;", bindings).evalAsFloat(evaluator) == 9, "next published evaluation works");
        roamingDefaults(evaluator);
        roamingSnapshotBudget(evaluator);
    }

    private static void roamingSnapshotBudget(ExpressionEvaluatorImpl<?> evaluator) throws Exception {
        var received = new Int2FloatOpenHashMapStruct(new Int2FloatOpenHashMap());
        ObjectBinding bindings = key -> key.equals("v")
                ? (ObjectBinding) name -> name.equals("roaming") ? (Variable) context -> received : null
                : null;
        int remote = StringPool.computeIfAbsent("remote_state");
        int other = StringPool.computeIfAbsent("new_remote_state");
        int[] locals = new int[128];
        var before = java.util.Map.of("v.roaming.remote_state", 0f);
        received.putProperty(remote, 0);
        for (int i = 0; i < locals.length; i++) {
            locals[i] = StringPool.computeIfAbsent("local_" + i);
            published("v.roaming.local_" + i + "=1;", bindings).evalAsFloat(evaluator);
        }
        require(received.getProperty(locals[126]) != null && received.getProperty(locals[127]) == null,
                "published roaming writes keep the 128-field budget");
        var after = java.util.Map.of("v.roaming.remote_state", 0f, "v.roaming.new_remote_state", 1f);
        ShowcaseStateValues.updateRoaming(received, before, after, ShowcaseStateValues.changed(before, after).roaming());
        require(Float.valueOf(0).equals(received.getProperty(remote)) && Float.valueOf(1).equals(received.getProperty(other)),
                "existing and new snapshot fields take priority on a full holder");
        require(java.util.Arrays.stream(locals).filter(name -> received.getProperty(name) != null).count() == 126,
                "only the one required model-local field is reclaimed");
        ShowcaseStateValues.updateRoaming(received, after, before, ShowcaseStateValues.changed(after, before).roaming());
        require(received.getProperty(other) == null, "removed snapshot field is absent rather than explicit zero");
        published("v.roaming.local_127=1;", bindings).evalAsFloat(evaluator);
        require(Float.valueOf(1).equals(received.getProperty(locals[127])), "removed snapshot key frees capacity");
        System.out.println("Published roaming snapshots preserve the field budget and authoritative values.");
    }

    private static void roamingDefaults(ExpressionEvaluatorImpl<?> evaluator) throws Exception {
        int outfit = StringPool.computeIfAbsent("outfit");
        var roaming = new RoamingStruct(1, new Int2FloatOpenHashMap());
        var received = new Int2FloatOpenHashMapStruct(new Int2FloatOpenHashMap());
        for (var holder : java.util.List.of(roaming, received)) {
            ObjectBinding bindings = key -> key.equals("v")
                    ? (ObjectBinding) name -> name.equals("roaming") ? (Variable) context -> holder : null
                    : null;
            var read = published("return v.roaming.outfit ?? 1;", bindings);
            require(read.evalAsFloat(evaluator) == 1, "missing roaming field uses the author's default");
            require(published("return v.roaming.outfit + 2;", bindings).evalAsFloat(evaluator) == 2,
                    "missing roaming field remains zero in arithmetic");
            holder.putProperty(outfit, 0);
            require(read.evalAsFloat(evaluator) == 0, "an explicit zero bypasses the default");
            holder.putProperty(outfit, 1);
            require(read.evalAsFloat(evaluator) == 1, "an explicit one bypasses the default");
        }
        int hidden = StringPool.computeIfAbsent("hide_wings");
        roaming.consumePendingBoneData();
        roaming.putProperty(hidden, 0);
        require(roaming.hasPendingChanges() && roaming.consumePendingBoneData().changedVariables().containsKey(hidden),
                "first explicit zero must synchronize");
        roaming.putProperty(hidden, 0);
        require(!roaming.hasPendingChanges(), "an unchanged zero need not synchronize again");
        System.out.println("MoLang roaming defaults passed: unset, explicit zero, explicit one, and first zero synchronization.");
    }

    private static MolangValue published(String source, ObjectBinding bindings) throws Exception {
        return new MolangValue(MolangParser.parsePublishedExpressions(source, bindings), true, true);
    }

    private static void expectParseLimit(String source, ObjectBinding bindings) throws Exception {
        try {
            MolangParser.parsePublishedExpressions(source, bindings);
        } catch (ParseException expected) {
            return;
        }
        throw new AssertionError("Expected published MoLang parse limit");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
