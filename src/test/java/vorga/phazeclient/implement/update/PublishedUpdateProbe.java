package vorga.phazeclient.implement.update;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class PublishedUpdateProbe {
    public static void main(String[] args) throws Exception {
        Path installedJar = Path.of(System.getProperty("phaze.updateProbe.installedJar"));
        Path publishedJar = Path.of(System.getProperty("phaze.updateProbe.publishedJar"));
        String expectedVersion = System.getProperty("phaze.updateProbe.version");
        String minecraftVersion = System.getProperty("phaze.updateProbe.minecraftVersion");
        String installedVersion = validateJars(installedJar, publishedJar, minecraftVersion, expectedVersion);
        try (URLClassLoader loader = new URLClassLoader(new URL[]{installedJar.toUri().toURL()},
                PublishedUpdateProbe.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.startsWith("vorga.phazeclient.implement.update.")) return super.loadClass(name, resolve);
                synchronized (getClassLoadingLock(name)) {
                    Class<?> result = findLoadedClass(name);
                    if (result == null) result = findClass(name);
                    if (resolve) resolveClass(result);
                    return result;
                }
            }
        }) {
            Class<?> service = loader.loadClass("vorga.phazeclient.implement.update.UpdateService");
            Object candidate = findPreferred(service, minecraftVersion, installedVersion);
            if (candidate == null) throw new AssertionError("No release found for Minecraft " + minecraftVersion);
            Class<?> type = candidate.getClass();
            if (!expectedVersion.equals(type.getMethod("version").invoke(candidate))
                    || !minecraftVersion.equals(type.getMethod("minecraftVersion").invoke(candidate))) {
                throw new AssertionError("Expected " + expectedVersion + " on " + minecraftVersion + ", found " + candidate);
            }
            Object next = findPreferred(service, minecraftVersion, expectedVersion);
            if (next != null && UpdateService.compareVersions((String) type.getMethod("version").invoke(next), expectedVersion) <= 0) {
                throw new AssertionError("An installed or older release was offered again: " + next);
            }
            Path directory = Path.of("build", "release-probe").toAbsolutePath();
            Files.createDirectories(directory);
            Path downloaded = Files.createTempFile(directory, "published-", ".jar");
            try {
                method(service, "download", String.class, Path.class).invoke(null,
                        type.getMethod("downloadUrl").invoke(candidate), downloaded);
                method(service, "verifyJar", Path.class, type).invoke(null, downloaded, candidate);
                String sha256 = hash(downloaded);
                if (!sha256.equals(hash(publishedJar))) {
                    throw new AssertionError("Published download differs from the locally verified release JAR");
                }
                System.out.println("Packaged updater probe passed (installed " + installedVersion + "): " + candidate);
                System.out.println("Download accepted by the updater. SHA-256=" + sha256);
            } finally {
                Files.deleteIfExists(downloaded);
            }
        }
    }

    static String validateJars(Path installedJar, Path publishedJar, String game, String expected) throws IOException {
        if (!UpdateService.isInstallableJar(installedJar)) throw new IOException("Invalid installed JAR: " + installedJar);
        if (!UpdateService.isInstallableJar(publishedJar)) throw new IOException("Invalid release JAR: " + publishedJar);
        String installed = UpdateService.readJarVersion(installedJar, game);
        String published = UpdateService.readJarVersion(publishedJar, game);
        if (!published.equals(expected)) {
            throw new IOException("Expected version " + expected + ", found " + published + " in " + publishedJar);
        }
        if (UpdateService.compareVersions(installed, published) >= 0) {
            throw new IOException("Installed version " + installed + " must be older than " + published);
        }
        return installed;
    }

    static Object findPreferred(Class<?> service, String game, String installed) throws ReflectiveOperationException {
        Method lookup;
        try {
            lookup = method(service, "findPreferred", String.class, String.class);
        } catch (NoSuchMethodException legacy) {
            // Earlier JARs inlined the source selection in the async startup check.
            try {
                Object primary = method(service, "findModrinth", String.class, String.class).invoke(null, game, installed);
                if (primary != null) return primary;
            } catch (InvocationTargetException failure) {
                if (!(failure.getCause() instanceof Exception)) throw failure;
                System.err.println("Modrinth lookup failed in installed JAR: " + failure.getCause());
            }
            lookup = method(service, "findGitHub", String.class, String.class);
        }
        return lookup.invoke(null, game, installed);
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameters) throws NoSuchMethodException {
        Method method = owner.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static String hash(Path path) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (var input = Files.newInputStream(path)) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
