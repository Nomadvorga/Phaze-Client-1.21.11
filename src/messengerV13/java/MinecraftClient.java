package net.minecraft.client;

/** Only the display name is requested by the legacy messenger. No game session is read. */
public final class MinecraftClient {
    public static MinecraftClient getInstance() { return new MinecraftClient(); }
    public MinecraftClient getSession() { return this; }
    public String getUsername() { return "LegacyPhaze"; }
}
