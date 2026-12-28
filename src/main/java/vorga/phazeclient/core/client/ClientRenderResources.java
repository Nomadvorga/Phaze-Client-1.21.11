package vorga.phazeclient.core.client;

import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.api.system.hud.HudRenderLifecycle;
import vorga.phazeclient.base.util.SkinAvatarService;
import vorga.phazeclient.implement.cosmetics.CosmeticsRenderer;
import vorga.phazeclient.implement.features.modules.hud.MinimapHud;
import vorga.phazeclient.implement.features.modules.hud.ServerAddressHud;
import vorga.phazeclient.implement.features.modules.packs.PackPreviewRenderer;
import vorga.phazeclient.implement.features.modules.trajectory.Predictions;
import vorga.phazeclient.implement.features.modules.trajectory.PredictionsRenderer;
import vorga.phazeclient.implement.waypoints.WaypointRenderer;

public final class ClientRenderResources {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeRenderResources");

    private ClientRenderResources() {}

    public static void close(MinecraftClient client) {
        clear(client, true);
    }

    public static void clear(MinecraftClient client) {
        clear(client, false);
    }

    static void disconnect(MinecraftClient client) {
        client.execute(() -> {
            release("minimap", () -> MinimapHud.getInstance().deactivate());
            releaseOverlays(true);
            release("cosmetic world state", CosmeticsRenderer::releaseWorld);
        });
    }

    private static void clear(MinecraftClient client, boolean stopping) {
        if (client == null) return;
        client.execute(() -> {
            release("HUD and 2D caches", HudRenderLifecycle::cleanup);
            releaseOverlays(stopping);
            release("server icon", () -> ServerAddressHud.getInstance().resetConnectionState());
            release("minimap", () -> MinimapHud.getInstance().releaseResources(client));
            release("chat head atlas", () -> SkinAvatarService.getInstance().release(client, stopping));
            release("cosmetic world state", CosmeticsRenderer::releaseWorld);
            release("cosmetic mesh buffers", () -> CosmeticsRenderer.releaseRenderBuffers(stopping));
            release("pack previews", () -> PackPreviewRenderer.clear(client));
        });
    }

    private static void releaseOverlays(boolean leavingWorld) {
        release("waypoint labels", WaypointRenderer::clear);
        release("prediction geometry", PredictionsRenderer::clear);
        // A resource reload must preserve the trajectories of projectiles still in flight.
        if (leavingWorld) release("projectile history", () -> Predictions.getInstance().releaseWorld());
    }

    private static void release(String name, Runnable cleanup) {
        try {
            cleanup.run();
        } catch (VirtualMachineError | ThreadDeath fatal) {
            throw fatal;
        } catch (RuntimeException | Error failure) {
            LOG.warn("Failed to release {}", name, failure);
        }
    }
}
