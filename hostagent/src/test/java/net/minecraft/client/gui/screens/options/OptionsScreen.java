package net.minecraft.client.gui.screens.options;
import net.minecraft.client.Minecraft; import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen; import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.GridLayout; import net.minecraft.network.chat.Component;
import java.util.function.Supplier;
/* A 26.1.2-shaped fixture: the normal video supplier simulates VulkanMod's cancellable mixin. */
public class OptionsScreen extends Screen {
    private static final Component VIDEO = Component.literal("Video Settings");
    private final Options options;
    public final GridLayout.RowHelper row = new GridLayout.RowHelper();
    public OptionsScreen(Minecraft minecraft, Options options) { super(minecraft); this.options = options; }
    public void init() { GridLayout.RowHelper helper = row; helper.addChild(openScreenButton(VIDEO, this::video)); }
    private Button openScreenButton(Component label, Supplier<Screen> screen) { return new Button(label, minecraft, screen); }
    private Screen video() {
        if (Boolean.getBoolean("cs.test.vanilla")) return new VideoSettingsScreen(this, minecraft, options);
        return new net.vulkanmod.config.gui.VOptionScreen(minecraft);
    }
}
