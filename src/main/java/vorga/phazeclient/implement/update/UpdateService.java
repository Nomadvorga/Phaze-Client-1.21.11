package vorga.phazeclient.implement.update;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import net.minecraft.SharedConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vorga.phazeclient.implement.messenger.MessengerToasts;
import vorga.phazeclient.base.util.WorkerShutdown;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.jar.JarFile;

public final class UpdateService {
    private static final Logger LOG = LoggerFactory.getLogger("PhazeUpdates");
    private static final String MODRINTH_PROJECT = "phazeclient";
    private static final String GITHUB_REPOSITORY = "Nomadvorga/Phaze-Client-1.21.11";
    private static final String USER_AGENT = "PhazeClient-Updater/1";
    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_JSON_BYTES = 2 * 1024 * 1024;
    private static final long MAX_JAR_BYTES = 128L * 1024L * 1024L;
    private static final Pattern VERSION_WITH_V = Pattern.compile("(?i)(?:^|[-_ ])v(\\d+(?:\\.\\d+){1,3})(?:[-_ .]|$)");
    private static final Pattern VERSION = Pattern.compile("(?:^|[-_ ])(\\d+(?:\\.\\d+){1,3})(?:[-_ .]|$)");
    private static final UpdateService INSTANCE = new UpdateService();

    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("Phaze Update Service").factory());
    private boolean checkStarted;
    private volatile boolean installing;
    private volatile boolean readyToRestart;
    private volatile boolean noticeDismissed;
    private volatile UpdateCandidate available;

    private UpdateService() {
    }

    public static UpdateService getInstance() {
        return INSTANCE;
    }

    public static UpdateCandidate available() {
        return INSTANCE.installing || INSTANCE.readyToRestart ? null : INSTANCE.available;
    }

    public static void checkAsync() {
        INSTANCE.startCheck(() -> findPreferred(SharedConstants.getGameVersion().name(), currentVersion()));
    }

    public static void installAvailable() {
        INSTANCE.startInstall(INSTANCE.available);
    }

    public static void ignore(String version) {
        if (version != null && !version.isBlank()) UpdatePreferences.get().ignore(version);
    }

    public static boolean isIgnored(String version) {
        return UpdatePreferences.get().isIgnored(version);
    }

    public static void dismissNoticeUntilRestart() {
        INSTANCE.noticeDismissed = true;
    }

    public static boolean shouldShowNotice(String version) {
        return version != null && !INSTANCE.noticeDismissed && !isIgnored(version);
    }

    public static int compareVersions(String left, String right) {
        int[] a = numericParts(left);
        int[] b = numericParts(right);
        int count = Math.max(a.length, b.length);
        for (int i = 0; i < count; i++) {
            int av = i < a.length ? a[i] : 0;
            int bv = i < b.length ? b[i] : 0;
            if (av != bv) return Integer.compare(av, bv);
        }
        return 0;
    }

    public void stop() {
        synchronized (this) {
            WorkerShutdown.cancel(executor);
            available = null;
            installing = false;
        }
        WorkerShutdown.await(executor);
    }

    synchronized void startCheck(Callable<UpdateCandidate> lookup) {
        if (checkStarted || executor.isShutdown()) return;
        checkStarted = true;
        executor.execute(() -> {
            try {
                UpdateCandidate candidate = lookup.call();
                synchronized (this) {
                    if (executor.isShutdown()) return;
                    available = candidate;
                }
                if (candidate != null) {
                    LOG.info("Phaze update available: {} for Minecraft {} via {}", candidate.version(),
                            candidate.minecraftVersion(), candidate.source());
                }
            } catch (Exception error) {
                LOG.debug("Phaze update check failed", error);
            }
        });
    }

    static UpdateCandidate findPreferred(String minecraftVersion, String currentVersion) throws IOException {
        return choosePreferred(minecraftVersion, currentVersion, UpdateService::findModrinth, UpdateService::findGitHub);
    }

    @FunctionalInterface
    interface ReleaseLookup {
        UpdateCandidate find(String minecraftVersion, String currentVersion) throws IOException;
    }

    static UpdateCandidate choosePreferred(String minecraftVersion, String currentVersion,
                                           ReleaseLookup modrinth, ReleaseLookup github) throws IOException {
        try {
            UpdateCandidate primary = modrinth.find(minecraftVersion, currentVersion);
            if (primary != null && compareVersions(primary.version(), currentVersion) > 0) return primary;
        } catch (IOException | RuntimeException unavailable) {
            LOG.debug("Modrinth update metadata unavailable; trying GitHub", unavailable);
        }
        UpdateCandidate fallback = github.find(minecraftVersion, currentVersion);
        return fallback != null && compareVersions(fallback.version(), currentVersion) > 0 ? fallback : null;
    }

    private synchronized void startInstall(UpdateCandidate candidate) {
        if (candidate == null || installing || readyToRestart || executor.isShutdown()) return;
        installing = true;
        executor.execute(() -> {
            try {
                try {
                    stageAndSchedule(candidate);
                } catch (Exception primaryFailure) {
                    if (executor.isShutdown()) return;
                    if (candidate.source() != UpdateCandidate.Source.MODRINTH) throw primaryFailure;
                    UpdateCandidate fallback = findGitHub(SharedConstants.getGameVersion().name(), currentVersion());
                    if (fallback == null) throw primaryFailure;
                    LOG.info("Modrinth update unavailable; trying GitHub release {}", fallback.version());
                    stageAndSchedule(fallback);
                }
                synchronized (this) {
                    if (executor.isShutdown()) return;
                    readyToRestart = true;
                    MessengerToasts.showRestartRequired();
                }
            } catch (Exception error) {
                if (!executor.isShutdown()) LOG.warn("Phaze update could not be installed", error);
            } finally {
                installing = false;
            }
        });
    }

    static String currentVersion() {
        return FabricLoader.getInstance().getModContainer("phaze")
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString())
                .orElse("0");
    }

    private static UpdateCandidate findModrinth(String minecraftVersion, String currentVersion) throws IOException {
        JsonArray versions = JsonParser.parseString(getText(
                "https://api.modrinth.com/v2/project/" + MODRINTH_PROJECT + "/version")).getAsJsonArray();
        List<UpdateCandidate> candidates = new ArrayList<>();
        for (JsonElement element : versions) {
            if (!element.isJsonObject()) continue;
            JsonObject version = element.getAsJsonObject();
            if (!isModrinthCompatible(version, minecraftVersion)) continue;
            String number = string(version, "version_number");
            if (number == null || compareVersions(number, currentVersion) <= 0) continue;
            JsonObject file = firstJar(version.getAsJsonArray("files"));
            if (file == null) continue;
            String url = string(file, "url");
            String name = string(file, "filename");
            if (url == null || name == null || !isAllowedDownloadUrl(url, UpdateCandidate.Source.MODRINTH)) continue;
            String sha512 = null;
            if (file.has("hashes") && file.get("hashes").isJsonObject()) {
                sha512 = string(file.getAsJsonObject("hashes"), "sha512");
            }
            candidates.add(new UpdateCandidate(number, minecraftVersion, safeFileName(name), url, sha512,
                    UpdateCandidate.Source.MODRINTH));
        }
        return candidates.stream().max(Comparator.comparing(UpdateCandidate::version, UpdateService::compareVersions)).orElse(null);
    }

    private static UpdateCandidate findGitHub(String minecraftVersion, String currentVersion) throws IOException {
        JsonArray releases = JsonParser.parseString(getText(
                "https://api.github.com/repos/" + GITHUB_REPOSITORY + "/releases?per_page=100")).getAsJsonArray();
        List<UpdateCandidate> candidates = new ArrayList<>();
        Pattern gameVersion = gitHubVersionPattern(minecraftVersion);
        for (JsonElement element : releases) {
            if (!element.isJsonObject()) continue;
            JsonObject release = element.getAsJsonObject();
            if (bool(release, "draft") || bool(release, "prerelease")) continue;
            String releaseName = string(release, "name");
            String tag = string(release, "tag_name");
            String version = extractClientVersion(tag, releaseName);
            if (version == null || compareVersions(version, currentVersion) <= 0) continue;
            JsonArray assets = release.has("assets") && release.get("assets").isJsonArray()
                    ? release.getAsJsonArray("assets") : new JsonArray();
            for (JsonElement assetElement : assets) {
                if (!assetElement.isJsonObject()) continue;
                JsonObject asset = assetElement.getAsJsonObject();
                String name = string(asset, "name");
                String url = string(asset, "browser_download_url");
                if (!isGitHubAssetCandidate(name, url, gameVersion)) continue;
                candidates.add(new UpdateCandidate(version, minecraftVersion, safeFileName(name), url, null,
                        UpdateCandidate.Source.GITHUB));
            }
        }
        return candidates.stream().max(Comparator.comparing(UpdateCandidate::version, UpdateService::compareVersions)).orElse(null);
    }

    private void stageAndSchedule(UpdateCandidate candidate) throws Exception {
        Path currentJar = installedJar();
        if (currentJar == null) throw new IOException("The current Phaze JAR location is not a regular file");
        Path installDirectory = currentJar.getParent();
        if (installDirectory == null) throw new IOException("The current Phaze JAR has no parent directory");
        Files.createDirectories(installDirectory);
        Path stagingDirectory = installDirectory.resolve(".phaze-update");
        Files.createDirectories(stagingDirectory);
        Path partial = stagingDirectory.resolve(candidate.fileName() + "." + UUID.randomUUID() + ".part");
        Path staged = stagingDirectory.resolve(candidate.fileName() + "." + UUID.randomUUID() + ".jar");
        try {
            download(candidate.downloadUrl(), partial);
            if (executor.isShutdown()) throw new InterruptedException();
            verifyJar(partial, candidate);
            Files.move(partial, staged, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            // The handoff to the installer is irreversible. Serialize it with stop().
            synchronized (this) {
                if (executor.isShutdown()) throw new InterruptedException();
                startInstaller(staged, currentJar);
            }
        } catch (Exception error) {
            Files.deleteIfExists(partial);
            Files.deleteIfExists(staged);
            throw error;
        }
    }

    private static Path installedJar() {
        return FabricLoader.getInstance().getModContainer("phaze")
                .map(UpdateService::originJar)
                .orElse(null);
    }

    private static Path originJar(ModContainer container) {
        try {
            ModOrigin origin = container.getOrigin();
            if (origin.getKind() != ModOrigin.Kind.PATH || origin.getPaths().size() != 1) return null;
            Path path = origin.getPaths().get(0).toAbsolutePath().normalize();
            return isInstallableJar(path) ? path : null;
        } catch (RuntimeException error) {
            return null;
        }
    }

    private static void startInstaller(Path staged, Path target) throws IOException {
        long parentPid = ProcessHandle.current().pid();
        Path directory = staged.getParent();
        if (directory == null) throw new IOException("Update staging directory is missing");
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        Path script = directory.resolve("install-update-" + UUID.randomUUID() + (windows ? ".ps1" : ".sh"));
        if (windows) {
            String stagedPath = powershellLiteral(staged.toAbsolutePath().toString());
            String targetPath = powershellLiteral(target.toAbsolutePath().toString());
            String backupPath = powershellLiteral(target.resolveSibling(target.getFileName() + ".phaze-backup")
                    .toAbsolutePath().toString());
            String scriptText = "$ErrorActionPreference = 'Stop'\n"
                    + "$parent = " + parentPid + "\n"
                    + "while (Get-Process -Id $parent -ErrorAction SilentlyContinue) { Start-Sleep -Milliseconds 500 }\n"
                    + "$staged = '" + stagedPath + "'\n$target = '" + targetPath + "'\n$backup = '" + backupPath + "'\n"
                    + "if (-not (Test-Path -LiteralPath $staged -PathType Leaf)) { exit 2 }\n"
                    + "if (Test-Path -LiteralPath $backup) { Remove-Item -LiteralPath $backup -Force }\n"
                    + "$moved = $false\n"
                    + "try { if (Test-Path -LiteralPath $target) { Move-Item -LiteralPath $target -Destination $backup -Force; $moved = $true }\n"
                    + "  Move-Item -LiteralPath $staged -Destination $target -Force\n"
                    + "  if (Test-Path -LiteralPath $backup) { Remove-Item -LiteralPath $backup -Force }\n"
                    + "} catch { if ($moved) { if (Test-Path -LiteralPath $target) { Remove-Item -LiteralPath $target -Force }; Move-Item -LiteralPath $backup -Destination $target -Force }; exit 3 }\n"
                    + "try { Remove-Item -LiteralPath $PSCommandPath -Force; Remove-Item -LiteralPath $PSScriptRoot -ErrorAction SilentlyContinue } catch {}\n";
            Files.writeString(script, "\uFEFF" + scriptText, StandardCharsets.UTF_8);
            new ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.toString()).start();
        } else {
            String scriptText = "#!/bin/sh\nwhile kill -0 " + parentPid + " 2>/dev/null; do sleep 0.5; done\n"
                    + "if [ -f '" + shellLiteral(staged) + "' ]; then mv -f '" + shellLiteral(staged) + "' '"
                    + shellLiteral(target) + "'; fi\nrm -f -- \"$0\"\n";
            Files.writeString(script, scriptText, StandardCharsets.UTF_8);
            script.toFile().setExecutable(true);
            new ProcessBuilder("/bin/sh", script.toString()).start();
        }
    }

    private static String powershellLiteral(String value) {
        return value.replace("'", "''");
    }

    private static String shellLiteral(Path value) {
        return value.toAbsolutePath().toString().replace("'", "'\\''");
    }

    private static void download(String url, Path destination) throws IOException {
        HttpURLConnection connection = open(url);
        try {
            connection.setInstanceFollowRedirects(true);
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("Update download returned HTTP " + status);
            String host = connection.getURL().getHost().toLowerCase(Locale.ROOT);
            if (!host.equals("cdn.modrinth.com") && !host.equals("github.com")
                    && !host.endsWith(".github.com") && !host.endsWith(".githubusercontent.com")) {
                throw new IOException("Update download redirected to an untrusted host");
            }
            long length = connection.getContentLengthLong();
            if (length > MAX_JAR_BYTES) throw new IOException("Update is too large");
            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                 var output = new BufferedOutputStream(Files.newOutputStream(destination))) {
                byte[] buffer = new byte[64 * 1024];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_JAR_BYTES) throw new IOException("Update is too large");
                    output.write(buffer, 0, count);
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void verifyJar(Path file, UpdateCandidate candidate) throws Exception {
        if (!Files.isRegularFile(file) || Files.size(file) < 128) throw new IOException("Downloaded update is empty");
        if (candidate.sha512() != null && !candidate.sha512().isBlank()
                && !candidate.sha512().equalsIgnoreCase(digest(file, "SHA-512"))) {
            throw new IOException("Downloaded update checksum does not match the release metadata");
        }
        if (!candidate.version().equals(readJarVersion(file, candidate.minecraftVersion()))) {
            throw new IOException("Downloaded JAR is not the selected Phaze version");
        }
    }

    static String readJarVersion(Path file, String minecraftVersion) throws IOException {
        try (JarFile jar = new JarFile(file.toFile())) {
            var entry = jar.getJarEntry("fabric.mod.json");
            if (entry == null) throw new IOException("Downloaded file is not a Fabric mod");
            JsonObject metadata;
            try (InputStream input = jar.getInputStream(entry)) {
                metadata = JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            }
            String version = string(metadata, "version");
            if (!"phaze".equals(string(metadata, "id")) || version == null || version.isBlank()) {
                throw new IOException("Missing Phaze ID or version in " + file);
            }
            if (!metadata.has("depends") || !metadata.get("depends").isJsonObject()
                    || !metadata.getAsJsonObject("depends").has("minecraft")
                    || !matchesMinecraft(metadata.getAsJsonObject("depends").get("minecraft"), minecraftVersion)) {
                throw new IOException(file + " is not compatible with Minecraft " + minecraftVersion);
            }
            return version;
        }
    }

    private static String digest(Path file, String algorithm) throws Exception {
        MessageDigest digest = MessageDigest.getInstance(algorithm);
        try (InputStream input = new BufferedInputStream(Files.newInputStream(file))) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder result = new StringBuilder(digest.getDigestLength() * 2);
        for (byte value : digest.digest()) result.append(String.format(Locale.ROOT, "%02x", value));
        return result.toString();
    }

    private static HttpURLConnection open(String url) throws IOException {
        if (Thread.currentThread().isInterrupted() || INSTANCE.executor.isShutdown()) {
            throw new java.io.InterruptedIOException("Update check cancelled");
        }
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(READ_TIMEOUT_MS);
        connection.setRequestProperty("User-Agent", USER_AGENT);
        connection.setRequestProperty("Accept", "application/json");
        return connection;
    }

    static boolean isModrinthCompatible(JsonObject version, String minecraftVersion) {
        return contains(version, "game_versions", minecraftVersion)
                && contains(version, "loaders", "fabric")
                && (!version.has("version_type") || "release".equals(string(version, "version_type")));
    }

    static boolean matchesMinecraft(JsonElement requirement, String minecraftVersion) {
        try {
            if (requirement.isJsonArray()) {
                for (JsonElement item : requirement.getAsJsonArray()) {
                    if (matchesMinecraft(item, minecraftVersion)) return true;
                }
                return false;
            }
            return VersionPredicate.parse(requirement.getAsString()).test(Version.parse(minecraftVersion));
        } catch (Exception invalid) {
            return false;
        }
    }

    private static Pattern gitHubVersionPattern(String minecraftVersion) {
        // Match the game, not a prefix of another patch or the client's -v<version> suffix.
        return Pattern.compile("(?i)(?<![\\d.v])" + Pattern.quote(minecraftVersion) + "(?!\\d|\\.\\d)");
    }

    static boolean isGitHubAssetCandidate(String name, String url, String minecraftVersion) {
        return isGitHubAssetCandidate(name, url, gitHubVersionPattern(minecraftVersion));
    }

    private static boolean isGitHubAssetCandidate(String name, String url, Pattern gameVersion) {
        return name != null && url != null && name.toLowerCase(Locale.ROOT).endsWith(".jar")
                && gameVersion.matcher(name).find() && isAllowedDownloadUrl(url, UpdateCandidate.Source.GITHUB);
    }

    static boolean isInstallableJar(Path path) {
        return path != null && Files.isRegularFile(path)
                && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar");
    }

    static boolean isAllowedDownloadUrl(String url, UpdateCandidate.Source source) {
        try {
            URI uri = URI.create(url);
            if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
            String host = uri.getHost();
            if (host == null) return false;
            host = host.toLowerCase(Locale.ROOT);
            return source == UpdateCandidate.Source.MODRINTH
                    ? host.equals("cdn.modrinth.com")
                    : host.equals("github.com") || host.endsWith(".github.com")
                    || host.endsWith(".githubusercontent.com");
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    private static String getText(String url) throws IOException {
        HttpURLConnection connection = open(url);
        try {
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new IOException("Update metadata returned HTTP " + status);
            try (InputStream input = new BufferedInputStream(connection.getInputStream())) {
                byte[] data = input.readNBytes(MAX_JSON_BYTES + 1);
                if (data.length > MAX_JSON_BYTES) throw new IOException("Update metadata is too large");
                return new String(data, StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static int[] numericParts(String value) {
        if (value == null) return new int[0];
        String clean = value.strip().replaceFirst("(?i)^v", "");
        String[] pieces = clean.split("[.-]");
        int[] result = new int[pieces.length];
        for (int i = 0; i < pieces.length; i++) {
            Matcher matcher = Pattern.compile("\\d+").matcher(pieces[i]);
            result[i] = matcher.find() ? Integer.parseInt(matcher.group()) : 0;
        }
        return result;
    }

    private static String extractClientVersion(String tag, String name) {
        String result = find(VERSION_WITH_V, tag);
        if (result != null) return result;
        result = find(VERSION_WITH_V, name);
        if (result != null) return result;
        return find(VERSION, tag);
    }

    private static String find(Pattern pattern, String value) {
        if (value == null) return null;
        Matcher matcher = pattern.matcher(value);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static JsonObject firstJar(JsonArray files) {
        if (files == null) return null;
        JsonObject fallback = null;
        for (JsonElement element : files) {
            if (!element.isJsonObject()) continue;
            JsonObject file = element.getAsJsonObject();
            String name = string(file, "filename");
            if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".jar")) continue;
            if (bool(file, "primary")) return file;
            if (fallback == null) fallback = file;
        }
        return fallback;
    }

    private static boolean contains(JsonObject object, String key, String value) {
        if (!object.has(key) || !object.get(key).isJsonArray()) return false;
        for (JsonElement element : object.getAsJsonArray(key)) {
            if (value.equals(element.getAsString())) return true;
        }
        return false;
    }

    private static String string(JsonObject object, String key) {
        return object != null && object.has(key) && object.get(key).isJsonPrimitive()
                ? object.get(key).getAsString() : null;
    }

    private static boolean bool(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() && object.get(key).getAsBoolean();
    }

    private static String safeFileName(String fileName) {
        String cleaned = Path.of(fileName).getFileName().toString();
        return cleaned.toLowerCase(Locale.ROOT).endsWith(".jar") ? cleaned : cleaned + ".jar";
    }
}
