package vorga.phazeclient.implement.cosmetics;

import com.google.gson.JsonObject;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

public final class CosmeticsSyncChecks {
    public static void main(String[] args) throws Exception {
        JsonObject profile = new JsonObject();
        profile.addProperty("selectedPet", "glass_snowglobe_pet");
        profile.addProperty("petEquipped", true);
        CosmeticsState.PetProfile.migrate(profile);
        check(profile.get("selected_pet").equals(profile.get("selectedPet"))
                && profile.get("equipped_pet").getAsBoolean(), "legacy pet lost");
        profile.addProperty("selected_pet", "gingerbread_cookie_pet");
        profile.addProperty("equipped_pet", false);
        CosmeticsState.PetProfile.migrate(profile);
        check(profile.get("selected_pet").getAsString().equals("gingerbread_cookie_pet")
                && !profile.get("equipped_pet").getAsBoolean(), "modern slot overwritten");

        CosmeticsSyncService sync = CosmeticsSyncService.getInstance();
        UUID id = UUID.randomUUID();
        JsonObject event = new JsonObject();
        event.addProperty("playerUuid", id.toString());
        var outfit = new java.util.EnumMap<CosmeticsState.CosmeticType, String>(CosmeticsState.CosmeticType.class);
        for (var item : CosmeticsCatalog.entries()) {
            outfit.put(item.type(), item.id());
            String encoded = CosmeticIds.encode(outfit::get);
            check(CosmeticIds.decode(encoded, true).equals(outfit), "round trip " + item.id());
        }
        String full = CosmeticIds.encode(outfit::get);
        check(full.equals("p211722131340f51560f70f811911a0eb10c11d11"), "server slot ranges changed");
        check(CosmeticIds.decode("none|none|none|glass_snowglobe_pet", true).isEmpty(), "legacy ID accepted");
        check(CosmeticIds.decode("p2101102", true).isEmpty(), "duplicate slot accepted");
        event.addProperty("cosmetic", full);
        event.addProperty("equipped", true);
        event.addProperty("updatedAt", 1L);
        event.addProperty("source", "other");
        sync.acceptEvent(event);
        Map<?, ?> states = (Map<?, ?>) field(sync, "states");
        Map<?, ?> confirmed = (Map<?, ?>) field(sync, "confirmedAt");
        check(states.isEmpty() && confirmed.isEmpty(), "foreign event accepted");
        event.remove("source");
        sync.acceptEvent(event);
        check(states.containsKey(id) && confirmed.containsKey(id), "legacy event ignored");
        outfit.forEach((type, name) -> check(name.equals(sync.selectionFor(id, type)), "missing " + type));
        event.addProperty("source", "phaze");
        event.addProperty("cosmetic", CosmeticIds.encode(type -> null));
        event.addProperty("equipped", false);
        event.addProperty("updatedAt", 2L);
        sync.acceptEvent(event);
        outfit.forEach((type, name) -> check(sync.selectionFor(id, type) == null, "not cleared " + type));

        int epoch = (int) field(sync, "cacheEpoch");
        sync.requestRefresh();
        var apply = CosmeticsSyncService.class.getDeclaredMethod("applyRoster",
                int.class, long.class, List.class, Map.class);
        apply.setAccessible(true);
        UUID extra = UUID.randomUUID();
        String handle = UUID.randomUUID().toString();
        var body = CosmeticsSyncService.queryBody(List.of(id), handle, 1, java.util.Set.of(id));
        check(body.keySet().equals(java.util.Set.of("playerUuids", "sources", "watch"))
                && body.getAsJsonObject("watch").keySet().equals(java.util.Set.of("id", "sequence")), "unexpected watch metadata");
        var partial = CosmeticsSyncService.queryBody(List.of(extra), handle, 2, java.util.Set.of(id, extra));
        check(partial.getAsJsonObject("watch").getAsJsonArray("players").size() == 2, "partial batch dropped live players");
        check(!CosmeticsSyncService.queryBody(List.of(id), null, 3, java.util.Set.of(id)).has("watch"), "legacy payload changed");
        apply.invoke(sync, epoch, Long.MAX_VALUE, List.of(id, extra), Map.of(extra, states.get(id)));
        check(states.containsKey(id) && !states.containsKey(extra) && confirmed.isEmpty(), "stale roster applied");
        var failed = CosmeticsSyncService.class.getDeclaredMethod("queryFailed", int.class, List.class, int.class);
        failed.setAccessible(true);
        failed.invoke(sync, epoch, List.of(id), 403);
        check(confirmed.isEmpty(), "stale rejection confirmed a player");
        apply.invoke(sync, epoch + 1, Long.MAX_VALUE, List.of(id), Map.of());
        check(states.isEmpty() && confirmed.containsKey(id), "fresh negative response ignored");
        long at = (long) confirmed.get(id);
        check(sync.unconfirmed(List.of(id, extra), at + 1000, true).equals(List.of(extra)), "fresh cache bypassed");
        check(sync.unconfirmed(List.of(id), at + 6000, false).equals(List.of(id)), "offline recovery stalled");
        check(sync.unconfirmed(List.of(id), at + 6000, true).isEmpty(), "healthy stream over-polled");
        check(sync.unconfirmed(List.of(id), at + 30000, true).equals(List.of(id)), "missed equip stays invisible");
        failed.invoke(sync, epoch + 1, List.of(extra), 403);
        check(!confirmed.containsKey(extra), "HTTP rejection cached as empty outfit");
        long backoff = (long) field(sync, "nextQueryAllowedMs");
        sync.requestRefresh();
        check((long) field(sync, "nextQueryAllowedMs") == backoff, "hello bypassed backoff");
        sync.requestRefresh(handle);
        sync.acceptEvent(event);
        check(sync.unconfirmed(List.of(id), System.currentTimeMillis(), true).equals(List.of(id)), "new watch skipped initial snapshot");
        var uncertain = CosmeticsSyncService.class.getDeclaredField("watchUncertain");
        uncertain.setAccessible(true);
        uncertain.setBoolean(sync, true);
        failed.invoke(sync, field(sync, "cacheEpoch"), List.of(), 0);
        check(sync.needsWatchUpdate(java.util.Set.of()), "timeout suppressed unsubscribe retry");
        sync.requestRefresh(handle);
        check(!sync.needsWatchUpdate(java.util.Set.of()), "fresh socket retained previous watch");

        var retry = CosmeticsSyncService.class.getDeclaredMethod("retryPublish", long.class, int.class);
        retry.setAccessible(true);
        long firstClick = System.currentTimeMillis();
        sync.publishLocalState();
        sync.publishLocalState();
        check(sync.publicationDue(firstClick), "repeated clicks postponed the next tick");
        long transientDelay = 500;
        for (int status : new int[]{429, 503, 0, 408, 503, 0, 0}) {
            long before = System.currentTimeMillis();
            retry.invoke(sync, field(sync, "session"), status);
            long delay = status == 429 ? 65_000L : transientDelay;
            if (status != 429) transientDelay = Math.min(5_000, transientDelay * 2);
            long deadline = (long) field(sync, "nextPublishAllowedMs");
            sync.publishLocalState();
            check(!sync.publicationDue(deadline - 1) && sync.publicationDue(deadline), "change skipped retry cooldown");
            check(deadline >= before + delay && deadline <= System.currentTimeMillis() + delay
                    && (long) field(sync, "publishAfterMs") < Long.MAX_VALUE, "incorrect retry for " + status);
        }
        var io = (ExecutorService) field(sync, "io");
        var worker = io.submit(Thread::currentThread).get(5, TimeUnit.SECONDS);
        int oldEpoch = (int) field(sync, "cacheEpoch");
        long previousSession = (long) field(sync, "session");
        long previousBackoff = (long) field(sync, "nextPublishAllowedMs");
        sync.onDisconnect();
        retry.invoke(sync, previousSession, 429);
        check(previousBackoff == (long) field(sync, "nextPublishAllowedMs"), "old session changed retry deadline");
        apply.invoke(sync, oldEpoch, Long.MAX_VALUE, List.of(extra), Map.of());
        check(confirmed.isEmpty(), "old server repopulated confirmations");
        sync.stop();
        sync.stop();
        sync.requestRefresh(handle);
        sync.acceptEvent(event);
        sync.publishLocalState();
        sync.tick(null);
        worker.join(1000);
        check(io.isTerminated() && !worker.isAlive(), "cosmetic worker survived shutdown");
        check(!sync.publicationDue(Long.MAX_VALUE) && states.isEmpty() && confirmed.isEmpty()
                && field(sync, "watchId") == null, "late events resurrected cosmetic sync");
    }

    private static Object field(CosmeticsSyncService sync, String name) throws ReflectiveOperationException {
        var field = CosmeticsSyncService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(sync);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
