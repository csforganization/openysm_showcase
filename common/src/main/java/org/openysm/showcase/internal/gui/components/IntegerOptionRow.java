package org.openysm.showcase.internal.gui.components;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.openysm.showcase.internal.gui.Option;
import org.openysm.showcase.internal.gui.OptionRow;

public final class IntegerOptionRow extends OptionRow<Integer> {
    private static final int INPUT_WIDTH = 72;
    private final Font font = Minecraft.getInstance().font;
    private final EditBox input;
    private final Component unit;
    private final Component zeroLabel;

    public IntegerOptionRow(int x, int y, int width, int height, String key, ModConfigSpec.IntValue config,
                            Component unit, Component zeroLabel) {
        super(x, y, width, height, configOption(key, config));
        this.unit = unit;
        this.zeroLabel = zeroLabel;
        input = new EditBox(font, INPUT_WIDTH, controlHeight(), getMessage());
        // Keep one extra character so overflowing input is rejected, not silently truncated to a valid int.
        input.setMaxLength(11);
        refresh();
        var spec = config.getSpec();
        input.setResponder(text -> {
            Integer value = readInteger(text);
            boolean valid = value != null && spec.test(value);
            option.setPending(valid ? value : null);
            input.setTextColor(valid ? EditBox.DEFAULT_TEXT_COLOR : 0xFFFF7777);
        });
    }

    private static Option<Integer> configOption(String key, ModConfigSpec.IntValue config) {
        var range = config.getSpec().<Integer>getRange();
        return new Option<>(key, config::get, config::set) {
            @Override
            public Component getDescription() {
                return Component.translatable("gui.openysm_showcase.config." + key + ".desc", range.getMin(), range.getMax());
            }
        };
    }

    private static Integer readInteger(String text) {
        if (!text.matches("[0-9]{1,10}")) return null;
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public boolean isValid() {
        return option.get() != null;
    }

    @Override
    public void refresh() {
        input.setValue(Integer.toString(option.get()));
    }

    @Override
    protected int controlWidth() {
        return INPUT_WIDTH + 4 + Math.max(font.width(unit), font.width(zeroLabel));
    }

    private void positionInput() {
        if (input.getX() != controlX()) input.setX(controlX());
        if (input.getY() != controlY()) input.setY(controlY());
    }

    @Override
    protected void renderControl(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        positionInput();
        input.extractRenderState(g, mouseX, mouseY, partialTick);
        Component suffix = Integer.valueOf(0).equals(option.get()) ? zeroLabel : unit;
        g.text(font, suffix, input.getRight() + 4, controlY() + (controlHeight() - 8) / 2, -1, false);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        positionInput();
        return input.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        return input.mouseDragged(event, dx, dy);
    }

    @Override
    public void setFocused(boolean focused) {
        super.setFocused(focused);
        input.setFocused(focused);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return input.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        return input.charTyped(event);
    }

    @Override
    public boolean preeditUpdated(PreeditEvent event) {
        return input.preeditUpdated(event);
    }
}
