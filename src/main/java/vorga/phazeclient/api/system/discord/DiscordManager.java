package vorga.phazeclient.api.system.discord;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.MinecraftClient;
import vorga.phazeclient.api.system.discord.utils.DiscordRichPresence;
import vorga.phazeclient.api.system.discord.utils.RPCButton;
import vorga.phazeclient.implement.features.modules.other.DiscordRpc;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Rich Presence over Discord's local IPC pipe; no native RPC library. */
public class DiscordManager {
    private final DiscordDaemonThread discordDaemonThread = new DiscordDaemonThread();
    private final Object refreshLock = new Object();
    private final DiscordIpcClient ipc = new DiscordIpcClient("1500846872087105639", this::ready);
    private volatile boolean running;
    private volatile DiscordInfo info = new DiscordInfo("Unknown", "", "");
    private final long startTimestamp = System.currentTimeMillis() / 1000;
    private volatile long worldJoinTimestamp = startTimestamp;
    private boolean refreshRequested;
    private boolean privacyRefreshRequested;
    // Accessed only on the client thread; GUI frames must not resample Minecraft state.
    private DiscordPresenceRenderer.Context context;
    private DiscordPresenceRenderer.Privacy contextPrivacy;
    private long contextSampleNanos;
    private long fpsSampleNanos;
    private double smoothedFps = -1;
    private String minecraftVersion;
    private String clientVersion;
    private volatile DiscordPresenceRenderer.Lines preview = new DiscordPresenceRenderer.Lines("", "");
    private DiscordPresenceRenderer.Context previewContext;
    private DiscordPresenceRenderer.Privacy previewPrivacy;
    private DiscordPresenceRenderer.Templates previewTemplates;

    public synchronized void init() {
        if (discordDaemonThread.getState() != Thread.State.NEW) return;
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) return;
        running = true;
        discordDaemonThread.setDaemon(true);
        discordDaemonThread.start();
    }

    /** Does not wait for a blocked pipe or disk operation on the client thread. */
    public void stopRPC() {
        running = false;
        discordDaemonThread.interrupt();
        requestPresenceRefresh();
        ipc.close();
    }

    public void requestPresenceRefresh() {
        synchronized (refreshLock) {
            refreshRequested = true;
            refreshLock.notifyAll();
        }
    }

    /** Privacy restrictions must not wait behind the ordinary update cooldown. */
    public void requestPrivacyRefresh() {
        synchronized (refreshLock) {
            privacyRefreshRequested = true;
            refreshRequested = true;
            refreshLock.notifyAll();
        }
    }

    private void ready(DiscordIpcClient.User user) {
        String avatar = user.avatar().isEmpty() ? ""
                : "https://cdn.discordapp.com/avatars/" + user.id() + "/" + user.avatar() + ".png";
        info = new DiscordInfo(user.username(), avatar, user.id());
    }

    /** Minecraft state and settings are read only on Minecraft's client thread. */
    private DiscordRichPresence createPresence() {
        DiscordRpc rpc = DiscordRpc.getInstance();
        if (rpc == null || !rpc.isEnabled()) return null;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || !mc.isOnThread()) return null;
        DiscordPresenceRenderer.Privacy privacy = privacy(rpc);
        DiscordPresenceRenderer.Context snapshot = captureContext(mc, privacy, true);
        DiscordPresenceRenderer.Lines lines = render(rpc, snapshot, privacy);
        preview = lines;
        DiscordRichPresence.Builder builder = new DiscordRichPresence.Builder()
                .setLargeImage("https://i.imgur.com/wJLeuBG.gif", "Phaze Client");
        if (!lines.details().isEmpty()) builder.setDetails(lines.details());
        if (!lines.state().isEmpty()) builder.setState(lines.state());
        switch (rpc.elapsedMode.getSelected()) {
            case "World" -> {
                if (snapshot.mode() != DiscordPresenceRenderer.Mode.MENU) builder.setStartTimestamp(worldJoinTimestamp);
            }
            case "Off" -> { }
            default -> builder.setStartTimestamp(startTimestamp);
        }
        return builder.setButtons(new RPCButton("Telegram Channel", "https://t.me/PhazeClient")).build();
    }

    private static DiscordPresenceRenderer.Privacy privacy(DiscordRpc rpc) {
        return new DiscordPresenceRenderer.Privacy(rpc.showServerName.isValue(),
                rpc.showWorldName.isValue(), rpc.showCoordinates.isValue());
    }

    private DiscordPresenceRenderer.Lines render(DiscordRpc rpc, DiscordPresenceRenderer.Context snapshot,
                                                 DiscordPresenceRenderer.Privacy privacy) {
        DiscordPresenceRenderer.Templates templates = new DiscordPresenceRenderer.Templates(
                rpc.menuDetails.getText(), rpc.menuState.getText(),
                rpc.singleplayerDetails.getText(), rpc.singleplayerState.getText(),
                rpc.detailsTemplate.getText(), rpc.stateTemplate.getText());
        if (snapshot != previewContext || !privacy.equals(previewPrivacy) || !templates.equals(previewTemplates)) {
            preview = DiscordPresenceRenderer.render(templates, snapshot, privacy);
            previewContext = snapshot;
            previewPrivacy = privacy;
            previewTemplates = templates;
        }
        return preview;
    }

    /** Safe to call before Discord connects or while the module is disabled. */
    public String getPreviewDetails() { return getPreview().details(); }
    public String getPreviewState() { return getPreview().state(); }

    public DiscordPresenceRenderer.Lines getPreview() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null && mc.isOnThread()) {
            DiscordRpc rpc = DiscordRpc.getInstance();
            if (rpc != null) {
                DiscordPresenceRenderer.Privacy privacy = privacy(rpc);
                preview = render(rpc, captureContext(mc, privacy, false), privacy);
            }
        }
        return preview;
    }

    private DiscordPresenceRenderer.Context captureContext(MinecraftClient mc,
                                                            DiscordPresenceRenderer.Privacy privacy, boolean force) {
        boolean inWorld = mc.world != null && mc.player != null;
        DiscordPresenceRenderer.Mode mode = !inWorld ? DiscordPresenceRenderer.Mode.MENU
                : mc.isInSingleplayer() ? DiscordPresenceRenderer.Mode.SINGLEPLAYER : DiscordPresenceRenderer.Mode.MULTIPLAYER;
        long nowNanos = System.nanoTime();
        if (!force && context != null && context.mode() == mode && privacy.equals(contextPrivacy)
                && nowNanos - contextSampleNanos < TimeUnit.SECONDS.toNanos(5)) return context;
        if (context == null || context.mode() != mode) smoothedFps = -1;
        if (smoothedFps < 0 || nowNanos - fpsSampleNanos >= TimeUnit.SECONDS.toNanos(5)) {
            int fps = Math.max(0, mc.getCurrentFps());
            smoothedFps = smoothedFps < 0 ? fps : smoothedFps * 0.65 + fps * 0.35;
            fpsSampleNanos = nowNanos;
        }
        if (minecraftVersion == null) {
            minecraftVersion = SharedConstants.getGameVersion().name();
            clientVersion = FabricLoader.getInstance().getModContainer("phaze")
                    .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("");
        }
        long now = System.currentTimeMillis() / 1000;
        Map<String, String> values = new HashMap<>();
        values.put("fps", String.valueOf(Math.round(smoothedFps)));
        values.put("mc_version", minecraftVersion);
        values.put("client_version", clientVersion);
        values.put("session_time", DiscordPresenceRenderer.formatDuration(now - startTimestamp));
        if (inWorld) {
            values.put("dimension", mc.world.getRegistryKey().getValue().getPath());
            values.put("player", mc.player.getGameProfile().name());
            values.put("health", String.valueOf((int) mc.player.getHealth()));
            values.put("biome", mc.world.getBiome(mc.player.getBlockPos()).getKey()
                    .map(key -> key.getValue().getPath()).orElse(""));
            values.put("world_time", DiscordPresenceRenderer.formatDuration(now - worldJoinTimestamp));
            if (mc.interactionManager != null && mc.interactionManager.getCurrentGameMode() != null) {
                values.put("gamemode", mc.interactionManager.getCurrentGameMode().getId());
            }
            var network = mc.getNetworkHandler();
            if (network != null) {
                values.put("players", String.valueOf(network.getListedPlayerListEntries().size()));
                var player = network.getPlayerListEntry(mc.player.getUuid());
                if (player != null && player.getLatency() >= 0) values.put("ping", String.valueOf(player.getLatency()));
            }
            if (mode == DiscordPresenceRenderer.Mode.MULTIPLAYER && privacy.showServerName()) {
                var server = mc.getCurrentServerEntry();
                if (server != null) {
                    values.put("server", server.address == null ? "" : server.address);
                    values.put("server_name", server.name == null ? "" : server.name);
                }
            }
            if (mode == DiscordPresenceRenderer.Mode.SINGLEPLAYER && privacy.showWorldName() && mc.getServer() != null) {
                values.put("world_name", mc.getServer().getSaveProperties().getLevelName());
            }
            if (privacy.showCoordinates()) {
                values.put("x", String.valueOf(mc.player.getBlockX()));
                values.put("y", String.valueOf(mc.player.getBlockY()));
                values.put("z", String.valueOf(mc.player.getBlockZ()));
            }
        }
        context = new DiscordPresenceRenderer.Context(mode, values);
        contextPrivacy = privacy;
        contextSampleNanos = nowNanos;
        return context;
    }

    /** Called by the central connection-event registration on the client thread. */
    public void onWorldJoin() {
        worldJoinTimestamp = System.currentTimeMillis() / 1000;
        context = null;
        requestPresenceRefresh();
    }

    /** Called by the central connection-event registration on the client thread. */
    public void onWorldDisconnect() {
        worldJoinTimestamp = 0;
        context = null;
        preview = new DiscordPresenceRenderer.Lines("", "");
        requestPresenceRefresh();
    }

    private class DiscordDaemonThread extends Thread {
        @Override
        public void run() {
            setName("Discord-RPC");
            DiscordPresenceRenderer.PublishPolicy publishPolicy = new DiscordPresenceRenderer.PublishPolicy();
            try {
                while (running) {
                    synchronized (refreshLock) {
                        refreshRequested = false;
                        if (privacyRefreshRequested) {
                            publishPolicy.reset();
                            privacyRefreshRequested = false;
                        }
                    }
                    long waitNanos = TimeUnit.SECONDS.toNanos(15);
                    try {
                        boolean connected = ipc.isConnected();
                        if (!connected) publishPolicy.reset();
                        if (connected || ipc.connect()) {
                            MinecraftClient client = MinecraftClient.getInstance();
                            if (client != null && running) {
                                Future<DiscordRichPresence> snapshot = client.submit(DiscordManager.this::createPresence);
                                try {
                                    DiscordRichPresence presence = snapshot.get(5, TimeUnit.SECONDS);
                                    synchronized (refreshLock) {
                                        // A newer setting arrived while this client-thread snapshot was being read.
                                        if (refreshRequested) continue;
                                    }
                                    String payload = presence == null ? null : presence.toJson().toString();
                                    long delayNanos = publishPolicy.delayNanos(payload, System.nanoTime());
                                    if (running && delayNanos == 0) {
                                        ipc.setActivity(presence);
                                        publishPolicy.published(payload, System.nanoTime());
                                    } else if (delayNanos > 0) {
                                        // Rebuild on expiry instead of sending this possibly superseded text.
                                        // New settings may wake this wait early; the publish deadline stays fixed.
                                        waitNanos = Math.min(waitNanos, delayNanos);
                                    }
                                } finally {
                                    if (!snapshot.isDone()) snapshot.cancel(false);
                                }
                            }
                        }
                    } catch (DiscordIpcClient.ActivityRejected rejected) {
                        publishPolicy.reset();
                        System.err.println("[Phaze] Discord IPC update failed: " + rejected);
                    } catch (InterruptedException interrupted) {
                        throw interrupted;
                    } catch (Exception exception) {
                        ipc.disconnect();
                        System.err.println("[Phaze] Discord IPC update failed: " + exception);
                    }
                    synchronized (refreshLock) {
                        if (running && !refreshRequested) TimeUnit.NANOSECONDS.timedWait(refreshLock, waitNanos);
                    }
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                running = false;
                ipc.close();
            }
        }
    }

    public boolean isRunning() { return running; }
    public DiscordInfo getInfo() { return info; }
    public void setInfo(DiscordInfo info) { this.info = info; }
    public record DiscordInfo(String userName, String avatarUrl, String userId) { }
}
