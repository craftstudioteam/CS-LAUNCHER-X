package net.minecraft.network.chat;
public interface Component { static MutableComponent literal(String value) { return new MutableComponent(value); } }
