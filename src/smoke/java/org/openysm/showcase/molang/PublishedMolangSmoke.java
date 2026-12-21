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
        privateProjectileSnapshots();
        modelMath();
    }

    private static void modelMath() throws Exception {
        var context = new org.openysm.showcase.geckolib3.core.molang.context.AnimationContext<>(new Object(), null, null, null);
        context.random = net.minecraft.util.RandomSource.create(42);
        var evaluator = new ExpressionEvaluatorImpl<>(context);
        ObjectBinding bindings = key -> key.equals("math")
                ? org.openysm.showcase.geckolib3.core.molang.builtin.MathBinding.INSTANCE : null;
        var cases = java.util.Map.ofEntries(
                java.util.Map.entry("hermite_blend(0)", 0f), java.util.Map.entry("hermite_blend(1)", 1f),
                java.util.Map.entry("hermite_blend(0.25)", 0.15625f), java.util.Map.entry("hermite(0.75)", 0.84375f),
                java.util.Map.entry("hermite_blend(-0.5)", 1f), java.util.Map.entry("hermite_blend(1.5)", 0f),
                java.util.Map.entry("random_integer(7,7)", 7f), java.util.Map.entry("randomi(-3,-3)", -3f),
                java.util.Map.entry("die_roll_integer(3,2,2)", 6f), java.util.Map.entry("rolli(3,-2,-2)", -6f),
                java.util.Map.entry("rolli(0,2,2)", 0f), java.util.Map.entry("rolli(1100,2,2)", 2048f),
                java.util.Map.entry("rolli(3,1000000000,1000000000)", 3_000_000_000f),
                java.util.Map.entry("atan2(1,0)", (float) (Math.PI / 2)), java.util.Map.entry("min_angle(540)", -180f));
        int errors = 0;
        for (var entry : cases.entrySet()) {
            float actual = published("return math." + entry.getKey() + ";", bindings).evalAsFloat(evaluator);
            if (actual != entry.getValue()) {
                System.out.println(entry.getKey() + ": expected " + entry.getValue() + ", got " + actual);
                errors++;
            }
        }
        var reference = net.minecraft.util.RandomSource.create(42);
        for (String call : java.util.List.of("randomi(5,2)", "die_roll_integer(1,2,5)")) {
            var expression = published("return math." + call + ";", bindings);
            for (int i = 0; i < 32; i++) {
                require(expression.evalAsFloat(evaluator) == 2 + reference.nextInt(3), "ordinary RNG sequence: " + call);
            }
        }
        for (String call : java.util.List.of("random_integer(-1500000000,1500000000)", "rolli(1,1500000000,-1500000000)")) {
            var expression = published("return math." + call + ";", bindings);
            for (int i = 0; i < 32; i++) {
                float expected = (float) (-1500000000L + (long) (reference.nextDouble() * 3000000000L));
                require(expression.evalAsFloat(evaluator) == expected, "wide RNG sequence: " + call);
            }
        }
        require(errors == 0, "model math mismatches: " + errors);
        System.out.println("Published model math passed: " + cases.size() + " cases including aliases and roll cap.");
    }

    private static void privateProjectileSnapshots() {
        int large = StringPool.computeIfAbsent("large_owner_field");
        int unset = StringPool.computeIfAbsent("removed_owner_field");
        int invalid = StringPool.computeIfAbsent("invalid_owner_field");
        int arrowOnly = StringPool.computeIfAbsent("arrow_local_field");
        var initial = new Int2FloatOpenHashMap();
        initial.put(invalid, Float.POSITIVE_INFINITY);
        var owner = new RoamingStruct(1, initial);
        owner.putProperty(large, 2_000_000f);
        owner.putProperty(unset, 0f);
        for (int i = 0; i < 140; i++) owner.putProperty(StringPool.computeIfAbsent("private_field_" + i), i);
        var before = owner.snapshotLocalValues();
        require(before.size() == 142 && before.get(large) == 2_000_000f && before.containsKey(unset)
                && !before.containsKey(invalid), "private samples accept finite values without wire magnitude or field limits");
        var arrow = new Int2FloatOpenHashMapStruct(new Int2FloatOpenHashMap(before));
        var sibling = new Int2FloatOpenHashMapStruct(new Int2FloatOpenHashMap(before));
        arrow.putProperty(arrowOnly, 3f);
        var next = new Int2FloatOpenHashMap(before);
        next.remove(unset);
        next.put(large, 0f);
        arrow.mergeLocalSnapshot(before, next);
        require(arrow.getProperty(unset) == null && Float.valueOf(0).equals(arrow.getProperty(large))
                && Float.valueOf(3).equals(arrow.getProperty(arrowOnly)), "merged sample distinguishes absence from zero and keeps arrow state");
        require(owner.getProperty(arrowOnly) == null && sibling.getProperty(arrowOnly) == null
                && Float.valueOf(2_000_000).equals(sibling.getProperty(large)), "arrow writes cannot change the owner or siblings");
        owner.putProperty(large, 5f);
        require(before.get(large) == 2_000_000f, "the captured frame cannot change with future owner writes");
        System.out.println("Private projectile samples preserve model-local values without sharing mutable state.");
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
        var controlled = new ShowcaseStateValues.InstanceRoaming();
        for (var holder : java.util.List.of(roaming, received, controlled)) {
            ObjectBinding bindings = key -> key.equals("v")
                    ? (ObjectBinding) name -> name.equals("roaming") ? (Variable) context -> holder : null
                    : null;
            var read = published("return v.roaming.outfit ?? 1;", bindings);
            require(read.evalAsFloat(evaluator) == 1, "missing roaming field uses the author's default");
            require(published("return v.roaming.outfit + 2;", bindings).evalAsFloat(evaluator) == 2,
                    "missing roaming field remains zero in arithmetic");
            published("v.roaming.outfit = v.roaming.outfit ?? 1;", bindings).evalAsFloat(evaluator);
            require(holder == roaming ? holder.getProperty(outfit) == null : Float.valueOf(1).equals(holder.getProperty(outfit)),
                    "published initialization must update only the per-instance holder, not the shared owner");
            holder.putProperty(outfit, 0);
            require(read.evalAsFloat(evaluator) == 0, "an explicit zero bypasses the default");
            published("v.roaming.outfit = v.roaming.outfit ?? 1;", bindings).evalAsFloat(evaluator);
            require(read.evalAsFloat(evaluator) == 0, "published initialization must preserve a deliberate zero scale");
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
