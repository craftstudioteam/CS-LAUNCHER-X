package net.minecraft.client.gui.screens.options;
import net.minecraft.client.Options; import net.minecraft.client.Minecraft; import net.minecraft.client.gui.screens.Screen;
public final class VideoSettingsScreen extends Screen {
    public final Screen parent; public final Options options;
    public VideoSettingsScreen(Screen parent, Minecraft minecraft, Options options) { super(minecraft); this.parent = parent; this.options = options; }
}
