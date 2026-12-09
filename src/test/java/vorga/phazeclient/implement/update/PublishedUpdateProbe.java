package vorga.phazeclient.implement.update;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Opt-in live check using the packaged updater, simulating an installed v1.2. */
public final class PublishedUpdateProbe {
    public static void main(String[] args) throws Exception {
        Path installedJar = Path.of(System.getProperty("phaze.updateProbe.installedJar"));
        Path publishedJar = Path.of(System.getProperty("phaze.updateProbe.publishedJar"));
        String expectedVersion = System.getProperty("phaze.updateProbe.version", "1.21");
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
            Method modrinth = method(service, "findModrinth", String.class, String.class);
            Method github = method(service, "findGitHub", String.class, String.class);
            Object preferred = modrinth.invoke(null, "1.21.11", "1.2");
            if (preferred != null) throw new AssertionError("A stable Modrinth release would take precedence: " + preferred);
            Object candidate = github.invoke(null, "1.21.11", "1.2");
            if (candidate == null) throw new AssertionError("The installed updater did not find the GitHub release");
            Class<?> type = candidate.getClass();
            if (!expectedVersion.equals(type.getMethod("version").invoke(candidate))) {
                throw new AssertionError("Unexpected release: " + candidate);
            }
            if (github.invoke(null, "1.21.4", "1.2") != null) {
                throw new AssertionError("The 1.21.11 release must not be selected for Minecraft 1.21.4");
            }
            if (github.invoke(null, "1.21.11", expectedVersion) != null) {
                throw new AssertionError("The installed release must not be offered again");
            }
            Path directory = Path.of("build", "release-probe").toAbsolutePath();
            Files.createDirectories(directory);
            Path downloaded = Files.createTempFile(directory, "published-", ".jar");
            try {
                method(service, "download", String.class, Path.class).invoke(null,
                        type.getMethod("downloadUrl").invoke(candidate), downloaded);
                method(service, "verifyJar", Path.class, type).invoke(null, downloaded, candidate);
                if (!hash(downloaded).equals(hash(publishedJar))) {
                    throw new AssertionError("Published download differs from the locally verified release JAR");
                }
                System.out.println("Packaged updater probe passed (installed version 1.2): " + candidate);
                System.out.println("GitHub download accepted by the updater; SHA-256=" + hash(downloaded));
                System.out.println("Wrong Minecraft and already-installed version rejected.");
            } finally {
                Files.deleteIfExists(downloaded);
            }
        }
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameters) throws Exception {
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
