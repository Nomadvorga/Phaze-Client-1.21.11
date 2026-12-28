package vorga.phazeclient.core.client;

import java.util.ArrayList;
import java.util.List;

import static vorga.phazeclient.core.client.ClientRenderResources.*;

public final class ClientRenderResourcesChecks {
    public static void main(String[] args) {
        expect(Event.DISCONNECT, "HUD and 2D caches", "HUD panels", "waypoint labels", "prediction geometry",
                "projectile history", "minimap", "cosmetic world state");
        expect(Event.RELOAD, "HUD and 2D caches", "waypoint labels", "prediction geometry", "server icon",
                "minimap", "chat head atlas", "cosmetic world state", "cosmetic mesh buffers", "pack previews");
        expect(Event.STOP, "HUD and 2D caches", "HUD panels", "waypoint labels", "prediction geometry",
                "projectile history", "server icon", "minimap", "chat head atlas", "cosmetic world state",
                "cosmetic mesh buffers", "pack previews", "pack display icon", "HUD text metrics");
        failures();
        System.out.println("Client render resource checks passed");
    }

    // Use the production owner list and dispatch code, substituting recorders for GPU work.
    private static void expect(Event event, String... expected) {
        var seen = new ArrayList<String>();
        var probes = OWNERS.stream().map(owner -> new Owner(owner.name(), owner.lifetime(),
                (client, actual) -> seen.add(actual == event ? owner.name() : "wrong event"))).toList();
        for (int run = 0; run < 2; run++) {
            seen.clear();
            release(null, event, probes);
            check(seen.equals(List.of(expected)), event + " cleanup order: " + seen);
        }
    }

    private static void failures() {
        var seen = new ArrayList<String>();
        Owner later = new Owner("later", Lifetime.CLIENT, (client, event) -> seen.add("later"));
        release(null, Event.STOP, List.of(
                new Owner("injected exception", Lifetime.WORLD, (client, event) -> {
                    seen.add("first");
                    throw new IllegalStateException("expected test failure");
                }),
                new Owner("injected error", Lifetime.RESOURCES, (client, event) -> {
                    seen.add("second");
                    throw new LinkageError("expected test failure");
                }), later));
        check(seen.equals(List.of("first", "second", "later")), "independent owners must still be released");

        var fatal = new VirtualMachineError("injected") {};
        try {
            release(null, Event.STOP, List.of(new Owner("fatal", Lifetime.CLIENT, (client, event) -> {
                throw fatal;
            }), later));
            throw new AssertionError("fatal error swallowed");
        } catch (VirtualMachineError failure) {
            check(failure == fatal && seen.size() == 3, "fatal VM failure must escape immediately");
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
