package net.minecraft.client.gui.components;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.network.chat.Component;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import java.util.function.Supplier;
public final class Button implements LayoutElement {
    public final Component label; private final Minecraft minecraft; private final Supplier<Screen> supplier;
    public Button(Component label, Minecraft minecraft, Supplier<Screen> supplier) { this.label = label; this.minecraft = minecraft; this.supplier = supplier; }
    public void press() { minecraft.setScreen(supplier.get()); }
}
