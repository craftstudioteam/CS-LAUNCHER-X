package net.vulkanmod.vulkan;
import java.util.ArrayList;
import net.vulkanmod.vulkan.framebuffer.SwapChain;
/** Test fixture matching the relevant VulkanMod 0.6.8 bytecode shape. */
public class Renderer {
    private final SwapChain swapChain;
    private final ArrayList<Long> renderFinishedSemaphores = new ArrayList<>();
    public int destroyed;
    public Renderer(int oldCount, int newCount) {
        swapChain = new SwapChain(newCount);
        for (int i = 0; i < oldCount; i++) renderFinishedSemaphores.add((long) i);
    }
    private void destroySyncObjects() {
        for (int i = 0; i < swapChain.getImagesNum(); i++) {
            renderFinishedSemaphores.get(i);
            destroyed++;
        }
    }
    public void cleanup() { destroySyncObjects(); }
}
