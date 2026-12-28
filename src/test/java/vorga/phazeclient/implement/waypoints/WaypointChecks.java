package vorga.phazeclient.implement.waypoints;

import vorga.phazeclient.implement.messenger.AnarchyDetector;

import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public final class WaypointChecks {
    private static final String WORLD = "a".repeat(64);
    private static final String OTHER = "sp-" + "b".repeat(64);
    private static int checks;

    public static void main(String[] args) throws Exception {
        names();
        anarchies();
        sanitizing();
        Path directory = Files.createTempDirectory("phaze-waypoint-checks-");
        try {
            Path file = directory.resolve("waypoints.json");
            storeLimits(file);
            roundTrip(file);
            tamperedFile(file);
            damagedFile(file);
            independentSaves(directory.resolve("local-worlds.json"));
            independentPorts(directory.resolve("server-worlds.json"));
            fullStore(directory.resolve("full.json"));
            maximumId(directory.resolve("id.json"));
            Path last = directory.resolve("last.json");
            var store = new WaypointStore(last);
            var point = waypoint(0L, "last", "minecraft:overworld", 1, 2, 3, 0);
            expect(store.put(WORLD, point) != null, "final edit accepted");
            WaypointStore.shutdown();
            WaypointStore.shutdown();
            expect(new WaypointStore(last).list(WORLD).size() == 1, "final edit drained before writer shutdown");
            expect(store.put(WORLD, point) == null, "late edits declined after writer shutdown");
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if (!thread.getName().equals("Phaze-Waypoints-Writer")) continue;
                thread.join(1000);
                expect(!thread.isAlive(), "writer exited");
            }
        } finally {
            try (var paths = Files.walk(directory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
        System.out.println("Waypoint checks passed: " + checks);
    }

    private static void anarchies() {
        expect("Анархия 103".equals(AnarchyDetector.parseFunTime("Анархия-103")), "FunTime anarchy line, no hyphen");
        expect("Анархия 7".equals(AnarchyDetector.parseFunTime(" ⚔ АНАРХИЯ #007 ")), "FunTime case, '#' and zeros");
        expect("Анархия 103".equals(AnarchyDetector.normalize("Анархия-103"))
                && "Прайм #1".equals(AnarchyDetector.normalize("Прайм #1")), "old hyphenated cards are normalized");
        expect("Лайт(1.20) #1".equals(AnarchyDetector.parseHolyWorld("Лайт(1.20) #1")), "HolyWorld mode with version");
        expect("Лайт(1.20) #14".equals(AnarchyDetector.parseHolyWorld("Лайт ( 1.20 )  # 14")), "HolyWorld version spacing");
        expect(AnarchyDetector.parseFunTime("Баланс: 103") == null, "FunTime ignores other numbers");
        expect("ДуоЛайм #13".equals(AnarchyDetector.parseHolyWorld("ДуоЛайм #13")), "HolyWorld duo");
        expect("КланЛайт #32".equals(AnarchyDetector.parseHolyWorld("  КланЛайт  #32")), "HolyWorld clan");
        expect("Прайм #1".equals(AnarchyDetector.parseHolyWorld("Прайм#1")), "HolyWorld prime without space");
        expect(AnarchyDetector.parseHolyWorld("Онлайн: 1200") == null, "HolyWorld ignores lines without '#'");
        expect(AnarchyDetector.isValidLabel("СолоЛайт #1") && AnarchyDetector.isValidLabel("Лайт(1.20) #1")
                && !AnarchyDetector.isValidLabel("bad\nlabel") && !AnarchyDetector.isValidLabel("<b>x</b>")
                && !AnarchyDetector.isValidLabel("x".repeat(25)), "label format");
    }

    private static void names() {
        expect(WaypointStore.cleanName("  Base \u00A7cred\n\t camp  ").equals("Base cred camp"), "name is cleaned");
        expect(WaypointStore.cleanName("x".repeat(80)).length() == WaypointStore.NAME_MAX, "name is capped");
        expect(WaypointStore.cleanName("\u200Bhidden\u202E").equals("hidden"), "format characters are dropped");
        expect(WaypointStore.cleanName(null).isEmpty(), "null name is empty");
    }

    private static void sanitizing() {
        Waypoint far = waypoint(0L, "far", "minecraft:overworld", 99_000_000.0D, 9_999.0D, -99_000_000.0D, 0x12345678);
        Waypoint clean = WaypointStore.sanitize(far);
        expect(clean.x() == WaypointStore.COORD_LIMIT && clean.z() == -WaypointStore.COORD_LIMIT, "x/z clamp to the border");
        expect(clean.y() == WaypointStore.Y_LIMIT, "y clamps");
        expect((clean.color() >>> 24) == 0xFF && (clean.color() & 0xFFFFFF) == 0x345678, "colour is opaque");
        expect(WaypointStore.sanitize(waypoint(0L, "nan", "minecraft:overworld", Double.NaN, 0, 0, 0)) == null, "NaN rejected");
        expect(WaypointStore.sanitize(waypoint(0L, "bad", "../../etc", 0, 0, 0, 0)) == null, "bad dimension rejected");
        expect(WaypointStore.sanitize(waypoint(0L, "r", "minecraft:the_end", 1.23456D, 2.0D, -3.005D, 0)).x() == 1.23D,
                "coordinates keep two decimals");
        expect(!WaypointStore.isValidWorldKey("not-a-key") && WaypointStore.isValidWorldKey(WORLD)
                && WaypointStore.isValidWorldKey(OTHER), "world key format");
    }

    private static void storeLimits(Path file) {
        WaypointStore store = new WaypointStore(file);
        int version = store.version();
        expect(store.put("bogus", waypoint(0L, "x", "minecraft:overworld", 0, 0, 0, 0)) == null, "bad world rejected");
        Waypoint first = store.put(WORLD, new Waypoint(0L, "Home", "minecraft:overworld", 10.5D, 64, -3.25D, 0xFF00FF00,
                true, true, false, true, 1L, 42L));
        expect(first != null && first.id() != 0L && store.version() > version, "draft gets an id and bumps the version");
        expect(store.findByMessage(WORLD, 42L) == first, "found by chat message");
        Waypoint renamed = store.put(WORLD, new Waypoint(first.id(), "Home 2", first.dimension(), first.x(), first.y(),
                first.z(), first.color(), true, true, false, true, first.createdAt(), first.messageId()));
        expect(store.list(WORLD).size() == 1 && renamed.name().equals("Home 2"), "same id replaces");
        for (int index = 1; index < WaypointStore.MAX_PER_WORLD; index++) {
            store.put(WORLD, waypoint(0L, "p" + index, "minecraft:the_nether", index, 70, index, 0xFF0000FF));
        }
        expect(store.isFull(WORLD) && store.put(WORLD, waypoint(0L, "over", "minecraft:overworld", 0, 0, 0, 0)) == null,
                "per-world limit holds");
        expect(store.snapshot(WORLD, "minecraft:overworld").size() == 1, "snapshot filters by dimension");
        Waypoint other = store.put(OTHER, waypoint(0L, "sp", "minecraft:overworld", 1, 2, 3, 0));
        expect(store.edit(WORLD, WORLD, renamed) == WaypointStore.Result.OK,
                "editing an existing point remains possible at capacity");
        expect(store.edit(OTHER, WORLD, other) == WaypointStore.Result.POINT_LIMIT
                        && store.find(OTHER, other.id()).equals(other), "full destination preserves the source of a move");
        expect(store.edit(null, OTHER, waypoint(0L, "invalid", "bad", 0, 0, 0, 1)) == WaypointStore.Result.INVALID_POINT,
                "invalid data has a distinct editor result");
        expect(store.delete(OTHER, other.id()) == WaypointStore.Result.OK
                        && store.delete(OTHER, other.id()) == WaypointStore.Result.MISSING
                        && store.edit(OTHER, OTHER, other) == WaypointStore.Result.MISSING,
                "stale editors cannot report deleted points as saved or deleted twice");
        expect(store.list(OTHER).isEmpty(), "removed");
        store.awaitPending();
        expect(Files.exists(file), "shutdown waits for the store writer");
    }

    private static void roundTrip(Path file) throws Exception {
        WaypointStore fresh = new WaypointStore(file);
        expect(fresh.list(WORLD).size() == WaypointStore.MAX_PER_WORLD, "all points reload");
        expect(fresh.list(OTHER).isEmpty(), "latest deletion is persisted even on immediate shutdown");
        Waypoint home = fresh.findByMessage(WORLD, 42L);
        expect(home != null && home.name().equals("Home 2") && home.x() == 10.5D && !home.showBeam(), "fields reload");
        expect(!Files.readString(file, StandardCharsets.UTF_8).contains("mc."), "no server address in the file");
    }

    private static void tamperedFile(Path file) throws Exception {
        String hostile = "{\"worlds\":{\"" + WORLD + "\":[{\"id\":5,\"name\":\"\u00A7kBad\",\"dimension\":\"minecraft:overworld\","
                + "\"x\":1e300,\"y\":-1e9,\"z\":\"nope\",\"color\":1},"
                + "{\"id\":6,\"name\":\"\u00A7kOk\",\"dimension\":\"minecraft:overworld\",\"x\":1e300,\"y\":-1e9,\"z\":2,\"color\":1},"
                + "{\"id\":6,\"name\":\"dup\",\"dimension\":\"minecraft:overworld\",\"x\":0,\"y\":0,\"z\":0,\"color\":1}],"
                + "\"../escape\":[{\"id\":7}]}}";
        Files.writeString(file, hostile, StandardCharsets.UTF_8);
        WaypointStore fresh = new WaypointStore(file);
        var list = fresh.list(WORLD);
        expect(list.size() == 1, "malformed and duplicate entries are skipped");
        Waypoint ok = list.get(0);
        expect(ok.name().equals("kOk") && ok.x() == WaypointStore.COORD_LIMIT && ok.y() == -WaypointStore.Y_LIMIT,
                "loaded entries are sanitized");
        expect(fresh.list("../escape").isEmpty(), "bad world keys are ignored");
        expect(fresh.edit(WORLD, WORLD, ok) == WaypointStore.Result.READ_ONLY
                        && fresh.delete(WORLD, ok.id()) == WaypointStore.Result.READ_ONLY,
                "a damaged file with one visible row is read-only, not full");
        expect(fresh.find(WORLD, ok.id()) == ok && Files.readString(file).equals(hostile),
                "failed edits leave the visible entry and original file untouched");
    }

    private static void damagedFile(Path file) throws Exception {
        Waypoint point = waypoint(0L, "new", "minecraft:overworld", 0, 64, 0, 1);
        for (String invalid : new String[] {"{", "{}", "{\"format\":2,\"worlds\":{}}"}) {
            Files.writeString(file, invalid);
            WaypointStore store = new WaypointStore(file);
            expect(store.put(WORLD, point) == null, "cannot replace an unreadable or unknown file");
            store.awaitPending();
            expect(Files.readString(file).equals(invalid), "unreadable file remains intact");
        }
        try (RandomAccessFile large = new RandomAccessFile(file.toFile(), "rw")) {
            large.setLength(WaypointStore.MAX_FILE_BYTES + 1);
        }
        WaypointStore oversized = new WaypointStore(file);
        expect(oversized.put(WORLD, point) == null, "cannot replace an oversized file");
        oversized.awaitPending();
        expect(Files.size(file) == WaypointStore.MAX_FILE_BYTES + 1, "oversized file remains intact");
    }

    private static void independentSaves(Path file) throws Exception {
        String display = "New World";
        Path first = Path.of("saves", "New World", ".");
        Path second = Path.of("saves", "New World (2)");
        String old = WaypointStore.worldHash("phaze-world-v1:" + display);
        WaypointStore store = new WaypointStore(file);
        Waypoint point = store.put(old, waypoint(0L, "Home", "minecraft:overworld", 1, 2, 3, 4));
        String a = store.singleplayerKey(first, display);
        String b = store.singleplayerKey(second, display);
        expect(!a.equals(b) && !a.equals(old), "same display name has independent save keys");
        expect(point.equals(store.find(a, point.id())) && point.equals(store.find(b, point.id())), "both inherit legacy points");
        expect(store.move(b, point, 6, 7, 8), "edit inherited point");
        store.remove(a, point.id());
        store.awaitPending();
        WaypointStore reopened = new WaypointStore(file);
        expect(reopened.singleplayerKey(first, display).equals(a) && reopened.list(a).isEmpty(), "deletion survives migration");
        expect(reopened.singleplayerKey(second, "Renamed").equals(b) && reopened.find(b, point.id()).x() == 6,
                "display name changes do not change the key");
        reopened.remove(b, point.id());
        reopened.awaitPending();
        WaypointStore restored = new WaypointStore(file);
        expect(restored.list(restored.singleplayerKey(second, display)).isEmpty(), "restoring display name preserves deletion");
        expect(point.equals(restored.find(old, point.id())), "original shared point remains recoverable");
        expect(!Files.readString(file).contains(display), "no display name or save directory in the file");
    }

    private static void independentPorts(Path file) throws Exception {
        String first = "b".repeat(64);
        String second = "c".repeat(64);
        Files.writeString(file, "{\"format\":1,\"worlds\":{\"" + WORLD + "\":[{\"id\":5,\"name\":\"Home\","
                + "\"dimension\":\"minecraft:overworld\",\"x\":0,\"y\":64,\"z\":0,\"color\":1}]}}");
        WaypointStore old = new WaypointStore(file);
        old.enterServer(WORLD, null);
        old.put(WORLD, waypoint(0L, "Only 25565", "minecraft:overworld", 1, 2, 3, 4));
        old.awaitPending();
        WaypointStore store = new WaypointStore(file);
        store.enterServer(first, WORLD);
        expect(store.list(first).size() == 1 && store.find(first, 5L) != null,
                "only pre-port points migrate after writing a new default-port point and restarting");
        store.remove(first, 5L);
        store.awaitPending();
        WaypointStore restarted = new WaypointStore(file);
        restarted.enterServer(first, WORLD);
        expect(restarted.list(first).isEmpty(), "deleted migrated points stay deleted on restart");
        restarted.enterServer(second, WORLD);
        expect(restarted.list(second).size() == 1 && restarted.list(WORLD).size() == 2,
                "a second port inherits old points without consuming or exposing new default-port data");
        restarted.awaitPending();
    }

    private static void maximumId(Path file) throws Exception {
        Files.writeString(file, "{\"worlds\":{\"" + WORLD + "\":[{\"id\":" + Long.MAX_VALUE
                + ",\"name\":\"Home\",\"dimension\":\"minecraft:overworld\",\"x\":0,\"y\":64,\"z\":0,\"color\":1}]}}");
        WaypointStore store = new WaypointStore(file);
        Waypoint added = store.put(WORLD, waypoint(0L, "Next", "minecraft:overworld", 4, 5, 6, 1));
        expect(added != null && added.id() > 0L && added.id() < Long.MAX_VALUE, "id generation tolerates overflow");
        store.awaitPending();
        expect(new WaypointStore(file).list(WORLD).size() == 2, "maximum id and new point reload together");
    }

    private static void fullStore(Path file) throws Exception {
        String shared = WaypointStore.worldHash("phaze-world-v1:Shared");
        String dimension = "m".repeat(32) + ":" + "d".repeat(48);
        String name = "\uD83C\uDF1F".repeat(WaypointStore.NAME_MAX);
        try (var writer = Files.newBufferedWriter(file)) {
            writer.write("{\"format\":1,\"worlds\":{");
            for (int world = 0; world < 256; world++) {
                if (world != 0) writer.write(',');
                writer.write("\"" + (world == 1 ? shared : "%064x".formatted(world)) + "\":[");
                for (int i = 1; i <= WaypointStore.MAX_PER_WORLD; i++) {
                    if (i != 1) writer.write(',');
                    writer.write("{\"id\":" + i + ",\"name\":\"" + name + "\",\"dimension\":\"" + dimension
                            + "\",\"x\":-29999999.99,\"y\":-4095.99,\"z\":-29999999.99,\"color\":-16777216}");
                }
                writer.write(']');
            }
            writer.write("}}");
        }
        expect(Files.size(file) > 2L * 1024L * 1024L, "fixture exceeds the old read limit");
        WaypointStore store = new WaypointStore(file);
        String last = "%064x".formatted(255);
        expect(store.isFull(last) && store.isFull("0".repeat(64)), "read every world in the file");
        store.enterServer("d".repeat(64), last);
        expect(store.list("d".repeat(64)).size() == WaypointStore.MAX_PER_WORLD
                        && store.delete("d".repeat(64), 1L) == WaypointStore.Result.READ_ONLY,
                "a server migration over capacity previews old data without locking the source");
        expect(store.edit(null, "a".repeat(64), waypoint(0L, "new", dimension, 0, 0, 0, 1)) == WaypointStore.Result.WORLD_LIMIT,
                "the world count cap has its own error distinct from the point limit");
        String current = store.singleplayerKey(Path.of("saves", "New World"), "Shared");
        Waypoint first = store.find(current, 1L);
        expect(first != null && !store.move(current, first, 3, 2, 1), "cannot edit a shared fallback at the world limit");
        store.remove(current, 1L);
        expect(first.equals(store.find(shared, 1L)), "cannot delete a shared fallback at the world limit");
        expect(store.move(last, store.find(last, 1L), 1, 2, 3), "edit the last world");
        store.awaitPending();
        WaypointStore reopened = new WaypointStore(file);
        expect(reopened.isFull("0".repeat(64)) && reopened.find(last, 1L).x() == 1,
                "writer output fits the read limit and earlier worlds survive");
    }

    private static Waypoint waypoint(long id, String name, String dimension, double x, double y, double z, int color) {
        return new Waypoint(id, name, dimension, x, y, z, color, true, true, true, true, 0L, 0L);
    }

    private static void expect(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
