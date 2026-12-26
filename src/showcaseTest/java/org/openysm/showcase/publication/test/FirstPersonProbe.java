package org.openysm.showcase.publication.test;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ChargedProjectiles;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.saveddata.maps.MapId;
import org.openysm.showcase.NativeLibLoader;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientOnlySelection;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.geckolib3.core.processor.FirstPersonVisibility;
import org.openysm.showcase.internal.compat.HoldMyItemsCompat;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/** Captures actual vanilla and Showcase draw calls, including the old stack in a lowering hand. */
public final class FirstPersonProbe implements ClientModInitializer {
    private static final String MODEL = ClientModelCatalog.localKey("showcase-fixture");
    private static final boolean HMI = Boolean.getBoolean("showcase.test.hmi");
    private static final String SWORD = "own-R-diamond_sword";
    private static final String VANILLA = "vanilla-R-diamond_sword";
    private static final String STICK = "vanilla-R-stick";
    private static final List<Step> STEPS = List.of(
            new Step("empty", Items.AIR, Items.AIR, "arm-RIGHT"),
            new Step("unbound", Items.STICK, Items.AIR, STICK),
            new Step("disabled", Items.DIAMOND_SWORD, Items.AIR, VANILLA),
            new Step("specific", Items.DIAMOND_SWORD, Items.AIR, SWORD, "hand-Sword"),
            new Step("external-off", Items.DIAMOND_SWORD, Items.AIR, SWORD, "hand-Sword"),
            new Step("short-id", Items.IRON_SWORD, Items.AIR, "own-R-iron_sword", "hand-ShortId"),
            new Step("tag", Items.GOLDEN_SWORD, Items.AIR, "own-R-golden_sword", "hand-Tagged"),
            new Step("type", Items.DIAMOND_AXE, Items.AIR, "own-R-diamond_axe", "hand-Axe"),
            new Step("trident", Items.TRIDENT, Items.AIR, "own-R-trident", "hand-Trident"),
            new Step("lance", Items.DIAMOND_SPEAR, Items.AIR, "own-R-diamond_spear", "hand-Lance"),
            new Step("map", Items.FILLED_MAP, Items.AIR, "map", "arm-LEFT", "arm-RIGHT"),
            new Step("third", Items.DIAMOND_SWORD, Items.AIR),
            new Step("swing", Items.DIAMOND_SWORD, Items.AIR, SWORD, "hand-Sword", "hand-Alternate", "world-Shock"),
            new Step("swing-disabled", Items.DIAMOND_SWORD, Items.AIR, VANILLA),
            new Step("charged", Items.CROSSBOW, Items.AIR, "own-R-crossbow", "hand-Charged"),
            new Step("discharged", Items.CROSSBOW, Items.AIR, "vanilla-R-crossbow"),
            new Step("charged-off", Items.AIR, Items.CROSSBOW, "arm-RIGHT", "own-L-crossbow", "hand-Charged"),
            new Step("cast", Items.FISHING_ROD, Items.AIR, "own-R-fishing_rod", "hand-Rod"),
            new Step("reeled", Items.FISHING_ROD, Items.AIR, "vanilla-R-fishing_rod"),
            new Step("bow", Items.BOW, Items.AIR, "own-R-bow", "hand-Bow"),
            new Step("aim", Items.BOW, Items.AIR, "own-R-bow", "hand-Center", "world-Shock"),
            new Step("end-aim", Items.STICK, Items.AIR, STICK),
            new Step("before-guard", Items.DIAMOND_SWORD, Items.AIR, SWORD, "hand-Sword"),
            new Step("instant-guard", Items.SHIELD, Items.AIR, "own-R-shield", "hand-Guard", "world-Aura"),
            new Step("rest", Items.SHIELD, Items.AIR, "own-R-shield", "hand-Shield"),
            new Step("normal-guard", Items.SHIELD, Items.AIR, "own-R-shield", "hand-Guard", "world-Aura"),
            new Step("conflict", Items.DIAMOND_SWORD, Items.SHIELD, VANILLA, "vanilla-L-shield"),
            new Step("both", Items.DIAMOND_SWORD, Items.SHIELD, VANILLA, "vanilla-L-shield", "world-Shock"),
            new Step("release", Items.STICK, Items.SHIELD, STICK, "own-L-shield", "hand-Sword", "world-Edge", "world-Shock"));

    private record Step(String name, Item main, Item off, Set<String> expected) {
        Step(String name, Item main, Item off, String... expected) {
            this(name, main, off, Set.of(expected));
        }

        Set<String> expectedDraws() {
            if (!HMI || name.equals("third") || name.equals("external-off")) return expected;
            // HMI continuously submits both arms, including the empty one.
            var draws = new HashSet<>(expected);
            draws.add("arm-LEFT");
            draws.add("arm-RIGHT");
            // After handover HMI also animates the item's attached edge. The shock stays in the world.
            if (draws.remove("world-Edge")) draws.add("hand-Edge");
            return draws;
        }
    }

    private static final TreeMap<String, Integer> SEEN = new TreeMap<>();
    private static final Set<String> FRAME = new HashSet<>();
    private static final StringBuilder REPORT = new StringBuilder();
    private static int index = -1, ticks, guarded, released, leaked, lostAura, frames, stepFrames;
    private static boolean inHands, failed, oldSword, mainGuard, offGuard;
    private boolean started;
    private static int fadingGuard, leakedGuard, fadingBow;
    private static int draws, javaDraws;
    private boolean compatibility;
    private static int swingTick;
    private static int boundedFrames;
    private static String use;

    public static float sampleDelta(float elapsed) {
        if (index < 0 || index >= STEPS.size() || elapsed <= 2 || !Boolean.getBoolean("showcase.test.boundCatchUp")) {
            return elapsed;
        }
        boundedFrames++;
        return 2;
    }

    public static void worldFrame() {
        oldSword = mainGuard = offGuard = inHands = false;
        FRAME.clear();
        use = null;
        if (index >= 0) stepFrames++;
        if (index >= 0 && index < STEPS.size() && swingTick == 0 && ticks >= 18 && frames >= 2
                && STEPS.get(index).name().startsWith("swing")) {
            // Fire at the start of an actual rendered frame. In a catch-up batch Minecraft
            // can otherwise finish a six-tick arm swing before it ever requests a pose.
            if (!SEEN.containsKey(STEPS.get(index).name().equals("swing") ? "hand-Sword" : VANILLA)) {
                fail("No resting sword before attack");
            }
            var player = Minecraft.getInstance().player;
            player.swing(MAIN_HAND);
            if (!player.swinging || player.swingingArm != MAIN_HAND) fail("Missing main-hand attack");
            swingTick = ticks;
        }
        if (sampling()) frames++;
    }

    // At low FPS several client ticks can run before a single render. Keep checking
    // handovers on every frame, but sample a settled pose only after actual draws.
    private static boolean sampling() {
        return index >= 0 && ticks >= 14 && stepFrames >= 4;
    }

    public static void pose(FirstPersonVisibility visibility) {
        String hold = visibility.activeHold(MAIN_HAND);
        use = visibility.activeUse(MAIN_HAND);
        oldSword = "hold_mainhand$minecraft:diamond_sword".equals(hold);
        mainGuard = visibility.holdPaused(MAIN_HAND) && "use_mainhand$minecraft:shield".equals(use);
        offGuard = "use_offhand$minecraft:shield".equals(visibility.activeUse(OFF_HAND));
    }

    public static void beginHands() {
        inHands = true;
    }

    public static void endHands() {
        inHands = false;
        if (index < 0 || index >= STEPS.size()) return;
        String phase = STEPS.get(index).name();
        if (phase.equals("swing") && FRAME.contains("world-Shock") && !FRAME.contains("hand-Alternate")) {
            fail("Attack lost its weapon");
        }
        if (phase.equals("instant-guard") && oldSword && mainGuard && FRAME.contains("own-R-shield")) {
            guarded++;
            if (!FRAME.contains("hand-Guard") || !FRAME.contains("world-Aura")) {
                lostAura++;
                fail("Stale hold changed the shield effect");
            }
        }
        if (phase.equals("end-aim") && "use_mainhand:bow".equals(use)) {
            fadingBow++;
            if (FRAME.contains("world-Center") || FRAME.contains("hand-Center") && !FRAME.contains("own-R-bow")) {
                fail("Fading centered bow reappeared as an effect");
            }
        }
        if (phase.equals("conflict") && oldSword && "use_mainhand$minecraft:shield".equals(use)) {
            fadingGuard++;
            if (FRAME.contains("world-Guard") || FRAME.contains("hand-Guard") && !FRAME.contains("own-R-shield")) {
                leakedGuard++;
                fail("Fading guard reappeared as an effect");
            }
        }
        if (phase.equals("release") && oldSword && offGuard && FRAME.contains(STICK)) {
            released++;
            if (!FRAME.contains("hand-Edge") || FRAME.contains("world-Sword") || FRAME.contains("world-Edge")
                    || !FRAME.contains("world-Shock")) {
                leaked++;
                fail("Shared prop was split during handover");
            }
        }
    }

    public static void geometry(String name) {
        if (name.startsWith("Probe")) draw((inHands ? "hand-" : "world-") + name.substring(5));
    }

    public static void item(String source, ItemDisplayContext hand, ItemStack stack) {
        if (!inHands || stack.isEmpty()) return;
        // HMI invokes the real item submission in a third-person context inside the hand pass.
        String side = switch (hand) {
            case FIRST_PERSON_LEFT_HAND -> "L";
            case FIRST_PERSON_RIGHT_HAND -> "R";
            case THIRD_PERSON_LEFT_HAND -> HMI ? "L" : null;
            case THIRD_PERSON_RIGHT_HAND -> HMI ? "R" : null;
            default -> null;
        };
        if (side == null) return;
        if (!FRAME.add("item-" + side)) fail("Duplicate item in " + side);
        draw(source + "-" + side + "-" + BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath());
    }

    public static void draw(String what) {
        if (!FRAME.add(what) && index >= 0) fail("Repeated draw " + what);
        if (sampling()) SEEN.merge(what, 1, Integer::sum);
    }

    /** Each geometry callback either finishes in native code or enters drawJava once. */
    public static void countGeometry(boolean javaPath) {
        if (!sampling()) return;
        if (javaPath) javaDraws++;
        else draws++;
    }

    private boolean finishPass() {
        REPORT.append("Paused sword/guard frames ").append(guarded)
                .append(", missing aura ").append(lostAura)
                .append(", departing shared frames ").append(released).append(", split prop ").append(leaked).append('\n');
        REPORT.append("Guard end frames ").append(fadingGuard).append(", leaked ").append(leakedGuard).append('\n');
        REPORT.append("Centered bow end frames ").append(fadingBow).append('\n');
        if (guarded == 0 || released == 0 || fadingGuard == 0 || fadingBow == 0) {
            fail("Required transition window was not rendered");
        }
        boolean nativePass = NativeLibLoader.isLoaded() && !compatibility;
        REPORT.append("Frames with catch-up limited to two client ticks ").append(boundedFrames).append('\n');
        boundedFrames = 0;
        REPORT.append("Geometry callbacks, native ").append(draws - javaDraws).append(", Java ").append(javaDraws).append('\n');
        if (draws == 0 || (nativePass ? javaDraws == draws : javaDraws != draws)) fail("Unexpected renderer");
        if (!nativePass) return true;
        // Change the same option as the in-game screen without restarting or reloading the model.
        GeneralConfig.USE_COMPATIBILITY_RENDERER.set(true);
        compatibility = true;
        index = guarded = released = leaked = lostAura = fadingGuard = leakedGuard = fadingBow = draws = javaDraws = 0;
        REPORT.append("Java compatibility renderer in the same client\n");
        return false;
    }

    private static void fail(String message) {
        REPORT.append("FAIL ").append(message).append(" at ").append(index).append('/').append(ticks)
                .append(' ').append(FRAME).append('\n');
        failed = true;
    }

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft client) {
        if (!started && client.gui.screen() instanceof TitleScreen title) {
            started = true;
            ClientOnlySelection.save(MODEL, "");
            client.createWorldOpenFlows().createFreshLevel("Hands", new LevelSettings("Hands", GameType.CREATIVE,
                    LevelSettings.DifficultySettings.DEFAULT, false, WorldDataConfiguration.DEFAULT),
                    new WorldOptions(20L, false, false), WorldPresets::createNormalWorldDimensions, title);
            return;
        }
        var player = client.player;
        if (player == null || client.getSingleplayerServer() == null || index >= STEPS.size()) return;
        var cap = PlayerCapability.get(player).orElse(null);
        if (cap == null || !cap.isModelReady() || !MODEL.equals(cap.getModelId())) return;
        if (index < 0) {
            REPORT.append(NativeLibLoader.isLoaded() ? "native\n" : "fallback\n");
            if (GeneralConfig.ENABLE_FIRST_PERSON_APPEARANCE.get()) fail("Effects enabled by default");
            if (HoldMyItemsCompat.enabled() != HMI) fail("Unexpected HMI state");
            REPORT.append("Hold My Items ").append(HoldMyItemsCompat.enabled()).append('\n');
            index = 0;
        }
        ticks++;
        boolean swing = STEPS.get(index).name().startsWith("swing");
        boolean complete = ticks >= 37 && frames >= 4 && (!swing || swingTick != 0 && ticks - swingTick >= 19);
        if (complete || ticks >= 160) {
            var current = STEPS.get(index);
            REPORT.append(current.name()).append(' ').append(SEEN).append('\n');
            if (!complete) fail("Incomplete frame sample");
            if (!SEEN.keySet().equals(current.expectedDraws())) fail("Expected " + current.expectedDraws());
            frames = stepFrames = swingTick = 0;
            if (++index == STEPS.size() && finishPass()) {
                REPORT.append(failed ? "FAILED\n" : "PASS\n");
                Signals.write("hands-report", REPORT.toString());
                client.stop();
                return;
            }
            SEEN.clear();
            ticks = 1;
        }
        var step = STEPS.get(index);
        String name = step.name();
        if (ticks != 1) return;
        GeneralConfig.ENABLE_FIRST_PERSON_APPEARANCE.set(!name.endsWith("disabled"));
        GeneralConfig.DISABLE_EXTERNAL_FP_ANIM.set(name.equals("external-off"));
        if (HoldMyItemsCompat.enabled() != (HMI && !name.equals("external-off"))) fail("HMI toggle ignored");
        client.options.setCameraType(name.equals("third") ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON);
        ItemStack main = new ItemStack(step.main());
        ItemStack off = new ItemStack(step.off());
        if (name.equals("map")) main.set(DataComponents.MAP_ID, new MapId(0));
        if (name.startsWith("charged")) (main.isEmpty() ? off : main).set(DataComponents.CHARGED_PROJECTILES,
                ChargedProjectiles.ofNonEmpty(List.of(new ItemStack(Items.ARROW))));
        if (name.equals("cast")) player.fishing = new FishingHook(player, player.level(), 0, 0);
        if (name.equals("reeled")) player.fishing = null;
        InteractionHand use = switch (name) {
            case "instant-guard", "normal-guard", "aim" -> MAIN_HAND;
            case "both", "release" -> OFF_HAND;
            default -> null;
        };
        client.options.keyUse.setDown(use != null);
        boolean keepOffhand = name.equals("release");
        if (!keepOffhand) player.stopUsingItem();
        player.setItemSlot(EquipmentSlot.MAINHAND, main.copy());
        if (!keepOffhand) player.setItemSlot(EquipmentSlot.OFFHAND, off.copy());
        if (use != null && !keepOffhand) player.startUsingItem(use);
        // Also change the main stack during the offhand guard's swing. The old controller
        // must still be contributing once Minecraft requests the new main-hand item.
        if (keepOffhand) player.swing(MAIN_HAND);
        var server = client.getSingleplayerServer();
        var id = player.getUUID();
        server.execute(() -> {
            var remote = server.getPlayerList().getPlayer(id);
            if (remote == null) return;
            if (!keepOffhand) remote.stopUsingItem();
            remote.setItemSlot(EquipmentSlot.MAINHAND, main);
            if (!keepOffhand) remote.setItemSlot(EquipmentSlot.OFFHAND, off);
            if (use != null && !keepOffhand) remote.startUsingItem(use);
        });
    }
}
