package vorga.phazeclient.implement.update;

import com.google.gson.JsonObject;

import java.nio.file.Files;
import java.nio.file.Path;

/** Pure checks for update ordering and candidate metadata, without network access. */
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
        check(!UpdateService.isGitHubAssetCandidate("PhazeClient.jar", "https://evil.example/update.jar", "1.21.11"),
                "GitHub fallback rejects untrusted asset hosts");
        check(UpdateService.isGitHubAssetCandidate("PhazeClient-1.21.11-v1.12.jar",
                        "https://github.com/Nomadvorga/Phaze-Client-1.21.11/releases/download/v1.12/PhazeClient-1.21.11-v1.12.jar",
                        "1.21.11"), "GitHub fallback accepts a compatible JAR asset");

        UpdateCandidate github = new UpdateCandidate("1.11", "1.21.11", "fallback.jar", "https://github.com/a/b.jar",
                null, UpdateCandidate.Source.GITHUB);
        UpdateCandidate modrinth = new UpdateCandidate("1.12", "1.21.11", "preferred.jar", "https://cdn.modrinth.com/a.jar",
                null, UpdateCandidate.Source.MODRINTH);
        check(UpdateService.choosePreferred(modrinth, github, "1.2") == modrinth,
                "Modrinth remains the preferred source when it has a newer build");
        check(UpdateService.choosePreferred(null, github, "1.2") == github,
                "GitHub is selected when Modrinth has no candidate");
        check(UpdateService.choosePreferred(null, github, "1.11") == null,
                "fallback does not select an already installed version");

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
        System.out.println("Update service checks passed: numeric ordering and candidate metadata");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
