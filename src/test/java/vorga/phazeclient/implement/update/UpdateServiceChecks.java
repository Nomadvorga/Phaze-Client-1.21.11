package vorga.phazeclient.implement.update;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

public final class UpdateServiceChecks {
    private UpdateServiceChecks() {
    }

    public static void main(String[] args) throws Exception {
        check(UpdateService.compareVersions("1.2", "1.12") < 0,
                "numeric version comparison must not compare 1.12 as a decimal");
        check(UpdateService.compareVersions("v1.12", "1.12.0") == 0,
                "leading v and trailing zeroes are equivalent");
        check(UpdateService.compareVersions("1.21.4", "1.21.11") < 0,
                "Minecraft version ordering is numeric");
        check(UpdateService.compareVersions("1.12", "1.2") > 0,
                "newer client versions sort above the installed version");

        JsonObject compatible = new JsonObject();
        compatible.add("game_versions", new com.google.gson.JsonArray());
        compatible.getAsJsonArray("game_versions").add("1.21.11");
        compatible.add("loaders", new com.google.gson.JsonArray());
        compatible.getAsJsonArray("loaders").add("fabric");
        compatible.addProperty("version_type", "release");
        check(UpdateService.isModrinthCompatible(compatible, "1.21.11"),
                "Modrinth accepts the running Minecraft and Fabric loader");
        compatible.getAsJsonArray("game_versions").set(0, new com.google.gson.JsonPrimitive("1.21.4"));
        check(!UpdateService.isModrinthCompatible(compatible, "1.21.11"),
                "Modrinth rejects a different Minecraft version");
        String githubUrl = "https://github.com/Nomadvorga/Phaze-Client-1.21.11/releases/download/v1.12/PhazeClient-1.21.11-v1.12.jar";
        String asset = "PhazeClient-1.21.11-v1.12.jar";
        check(!UpdateService.isGitHubAssetCandidate(asset, "https://evil.example/update.jar", "1.21.11"),
                "GitHub fallback rejects untrusted asset hosts");
        check(UpdateService.isGitHubAssetCandidate(asset, githubUrl, "1.21.11"),
                "GitHub fallback accepts a compatible JAR asset");
        check(!UpdateService.isGitHubAssetCandidate(asset, githubUrl, "1.21.1")
                        && !UpdateService.isGitHubAssetCandidate(asset, githubUrl, "1.21")
                        && !UpdateService.isGitHubAssetCandidate(asset, githubUrl, "1.12"),
                "a patch prefix or client version does not identify the running game");
        check(UpdateService.isGitHubAssetCandidate("PhazeClient-v1.7-mc26.3.jar", githubUrl, "26.3"),
                "the version can also precede the JAR extension");

        UpdateCandidate github = new UpdateCandidate("1.11", "1.21.11", "fallback.jar", "https://github.com/a/b.jar",
                null, UpdateCandidate.Source.GITHUB);
        UpdateCandidate modrinth = new UpdateCandidate("1.12", "1.21.11", "preferred.jar", "https://cdn.modrinth.com/a.jar",
                null, UpdateCandidate.Source.MODRINTH);
        UpdateService.ReleaseLookup preferred = (game, installed) -> modrinth;
        UpdateService.ReleaseLookup fallback = (game, installed) -> github;
        UpdateService.ReleaseLookup empty = (game, installed) -> null;
        check(UpdateService.choosePreferred("1.21.11", "1.2", preferred, (game, installed) -> {
            throw new AssertionError("A newer Modrinth release must avoid a GitHub request");
        }) == modrinth, "Modrinth has priority");
        check(UpdateService.choosePreferred("1.21.11", "1.2", empty, fallback) == github,
                "GitHub is selected when Modrinth has no candidate");
        check(UpdateService.choosePreferred("1.21.11", "1.2", (game, installed) -> {
            throw new IOException("Modrinth unavailable");
        }, fallback) == github, "a failed request must fall back to GitHub");
        check(UpdateService.choosePreferred("1.21.11", "1.2", (game, installed) -> {
            throw new IllegalStateException("Invalid metadata");
        }, fallback) == github, "invalid Modrinth metadata must fall back to GitHub");
        check(UpdateService.choosePreferred("1.21.11", "1.11", empty, fallback) == null,
                "fallback does not select an already installed version");
        check(UpdateService.choosePreferred("1.21.11", "1.12", preferred, fallback) == null,
                "neither current nor older versions are offered");

        Path temporaryJar = Files.createTempFile("phaze-update-check", ".jar");
        try {
            check(UpdateService.isInstallableJar(temporaryJar), "regular JAR files are installable targets");
            check(!UpdateService.isInstallableJar(temporaryJar.resolve("nested.jar")),
                    "missing or nested paths are not installable targets");
        } finally {
            Files.deleteIfExists(temporaryJar);
        }

        UpdateCandidate candidate = new UpdateCandidate("1.12", "1.21.11", "PhazeClient.jar",
                "https://cdn.modrinth.com/data/test.jar", "abc", UpdateCandidate.Source.MODRINTH);
        check(candidate.version().equals("1.12") && candidate.minecraftVersion().equals("1.21.11"),
                "candidate keeps release and Minecraft versions together");
        check(candidate.source() == UpdateCandidate.Source.MODRINTH,
                "candidate records its preferred source");
        checkProbeInputs();
        check(PublishedUpdateProbe.findPreferred(LegacyLookup.class, "26.3", "1.2").equals("Modrinth"),
                "the legacy probe accepts a Modrinth release without querying GitHub");
        check(PublishedUpdateProbe.findPreferred(LegacyLookup.class, "26.3", "1.3").equals("GitHub"),
                "the legacy probe falls back to GitHub on empty results");
        check(PublishedUpdateProbe.findPreferred(CurrentLookup.class, "26.3", "1.3").equals("26.3/1.3"),
                "a packaged updater with findPreferred controls the selection itself");
        lateResultAfterStop(candidate);
        System.out.println("Update service checks passed: ordering, source selection, game versions and probe metadata");
    }

    private static void lateResultAfterStop(UpdateCandidate candidate) throws Exception {
        var service = UpdateService.getInstance();
        var started = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var thread = new AtomicReference<Thread>();
        service.startCheck(() -> {
            thread.set(Thread.currentThread());
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException expected) {
                cancelled.countDown();
            }
            return candidate; // Simulate a lookup that delivered a result despite cancellation.
        });
        try {
            check(started.await(5, TimeUnit.SECONDS), "update worker started");
        } finally {
            service.stop();
        }
        service.stop();
        service.startCheck(() -> { throw new AssertionError("late update check started"); });
        thread.get().join(1000);
        check(cancelled.getCount() == 0 && !thread.get().isAlive(), "update worker interrupted and terminated");
        check(UpdateService.available() == null, "a late update cannot publish after stop");
    }

    private static void checkProbeInputs() throws IOException {
        Path directory = Files.createTempDirectory("phaze-update-probe");
        Path old = directory.resolve("installed.jar");
        Path release = directory.resolve("release.jar");
        try {
            writeJar(old, "phaze", "1.3");
            writeJar(release, "phaze", "1.31");
            check(PublishedUpdateProbe.validateJars(old, release, "26.3", "1.31").equals("1.3"),
                    "the installed version comes from metadata, independent of the file name");
            expectRejected(old, release, "26.2", "1.31", "not compatible");
            expectRejected(old, release, "26.3", "1.21", "Expected version");
            expectRejected(old, old, "26.3", "1.3", "must be older");
            writeJar(old, "another-mod", "1.3");
            expectRejected(old, release, "26.3", "1.31", "Phaze ID");
        } finally {
            Files.deleteIfExists(old);
            Files.deleteIfExists(release);
            Files.deleteIfExists(directory);
        }
    }

    private static void expectRejected(Path installed, Path release, String game, String version, String reason) {
        try {
            PublishedUpdateProbe.validateJars(installed, release, game, version);
            throw new AssertionError("Invalid probe inputs accepted: " + reason);
        } catch (IOException expected) {
            check(expected.getMessage().contains(reason), "unexpected failure: " + expected);
        }
    }

    private static void writeJar(Path file, String id, String version) throws IOException {
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(file))) {
            jar.putNextEntry(new JarEntry("fabric.mod.json"));
            jar.write("""
                    {"id":"%s","version":"%s","depends":{"minecraft":"~26.3"}}
                    """.formatted(id, version).getBytes(StandardCharsets.UTF_8));
        }
    }

    private static final class CurrentLookup {
        private static String findPreferred(String game, String installed) {
            return game + "/" + installed;
        }
    }

    private static final class LegacyLookup {
        private static String findModrinth(String game, String installed) {
            return installed.equals("1.2") ? "Modrinth" : null;
        }

        private static String findGitHub(String game, String installed) {
            check(installed.equals("1.3"), "unnecessary legacy GitHub request");
            return "GitHub";
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
