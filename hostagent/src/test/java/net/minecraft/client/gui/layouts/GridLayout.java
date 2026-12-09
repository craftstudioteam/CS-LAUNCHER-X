package net.minecraft.client.gui.layouts;
import java.util.ArrayList; import java.util.List;
public final class GridLayout {
    public static final class RowHelper {
        public final List<LayoutElement> entries = new ArrayList<>();
        public LayoutElement addChild(LayoutElement entry) { entries.add(entry); return entry; }
    }
}
