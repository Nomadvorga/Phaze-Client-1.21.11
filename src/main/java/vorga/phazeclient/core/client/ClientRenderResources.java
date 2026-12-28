package vorga.phazeclient.core.client;

import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.api.system.hud.HudRenderLifecycle;
import vorga.phazeclient.base.util.SkinAvatarService;
import vorga.phazeclient.implement.cosmetics.CosmeticsRenderer;
import vorga.phazeclient.implement.features.modules.hud.MinimapHud;
import vorga.phazeclient.implement.features.modules.hud.PackDisplayHud;
import vorga.phazeclient.implement.features.modules.hud.ServerAddressHud;
import vorga.phazeclient.implement.features.modules.packs.PackPreviewRenderer;
import vorga.phazeclient.implement.features.modules.trajectory.Predictions;
import vorga.phazeclient.implement.features.modules.trajectory.PredictionsRenderer;
import vorga.phazeclient.implement.hud.CustomHudRenderer;
import vorga.phazeclient.implement.hud.HudTextDraw;
import vorga.phazeclient.implement.waypoints.WaypointRenderer;

import java.util.List;

public final class ClientRenderResources {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeRenderResources");

    enum Event { DISCONNECT, RELOAD, STOP }

    enum Lifetime {
        WORLD, RESOURCES, WORLD_AND_RESOURCES, CLIENT;

        boolean endsAt(Event event) {
            return switch (event) {
                case DISCONNECT -> this == WORLD || this == WORLD_AND_RESOURCES;
                case RELOAD -> this == RESOURCES || this == WORLD_AND_RESOURCES;
                case STOP -> true;
            };
        }
    }

    @FunctionalInterface
    interface Cleanup {
        void release(MinecraftClient client, Event event);
    }

    record Owner(String name, Lifetime lifetime, Cleanup cleanup) {}

    // Resolve singletons inside each callback. A failed owner must not prevent later owners from closing.
    static final List<Owner> OWNERS = List.of(
            new Owner("HUD and 2D caches", Lifetime.WORLD_AND_RESOURCES, (client, event) -> {
                if (event == Event.DISCONNECT) HudRenderLifecycle.releaseWorld();
                else HudRenderLifecycle.cleanup();
            }),
            new Owner("HUD panels", Lifetime.WORLD, (client, event) -> CustomHudRenderer.releaseWorld()),
            new Owner("waypoint labels", Lifetime.WORLD_AND_RESOURCES, (client, event) -> WaypointRenderer.clear()),
            new Owner("prediction geometry", Lifetime.WORLD_AND_RESOURCES, (client, event) -> PredictionsRenderer.clear()),
            // A reload must preserve the trajectories of projectiles still in flight.
            new Owner("projectile history", Lifetime.WORLD, (client, event) -> Predictions.getInstance().releaseWorld()),
            // ConnectionScoped already releases the server icon on disconnect.
            new Owner("server icon", Lifetime.RESOURCES, (client, event) -> ServerAddressHud.getInstance().resetConnectionState()),
            new Owner("minimap", Lifetime.WORLD_AND_RESOURCES, (client, event) -> {
                if (event == Event.DISCONNECT) MinimapHud.getInstance().deactivate();
                else MinimapHud.getInstance().releaseResources(client);
            }),
            new Owner("chat head atlas", Lifetime.RESOURCES, (client, event) ->
                    SkinAvatarService.getInstance().release(client, event == Event.STOP)),
            new Owner("cosmetic world state", Lifetime.WORLD_AND_RESOURCES, (client, event) -> CosmeticsRenderer.releaseWorld()),
            new Owner("cosmetic mesh buffers", Lifetime.RESOURCES, (client, event) ->
                    CosmeticsRenderer.releaseRenderBuffers(event == Event.STOP)),
            new Owner("pack previews", Lifetime.RESOURCES, (client, event) -> PackPreviewRenderer.clear(client)),
            // The reload listener invalidates text metrics and refreshes the icon asynchronously.
            new Owner("pack display icon", Lifetime.CLIENT, (client, event) -> PackDisplayHud.getInstance().releaseIcon(client)),
            new Owner("HUD text metrics", Lifetime.CLIENT, (client, event) -> HudTextDraw.invalidateWidths())
    );

    private ClientRenderResources() {}

    public static void close(MinecraftClient client) {
        schedule(client, Event.STOP);
    }

    public static void clear(MinecraftClient client) {
        schedule(client, Event.RELOAD);
    }

    static void disconnect(MinecraftClient client) {
        schedule(client, Event.DISCONNECT);
    }

    private static void schedule(MinecraftClient client, Event event) {
        if (client != null) client.execute(() -> release(client, event, OWNERS));
    }

    static void release(MinecraftClient client, Event event, List<Owner> owners) {
        for (Owner owner : owners) {
            if (!owner.lifetime().endsAt(event)) continue;
            try {
                owner.cleanup().release(client, event);
            } catch (VirtualMachineError | ThreadDeath fatal) {
                throw fatal;
            } catch (RuntimeException | Error failure) {
                LOG.warn("Failed to release {} on {}", owner.name(), event, failure);
            }
        }
    }
}
