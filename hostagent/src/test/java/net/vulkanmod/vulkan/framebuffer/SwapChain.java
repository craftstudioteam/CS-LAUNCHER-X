package net.vulkanmod.vulkan.framebuffer;
public class SwapChain {
    private final int count;
    public SwapChain(int count) { this.count = count; }
    public int getImagesNum() { return count; }
}
