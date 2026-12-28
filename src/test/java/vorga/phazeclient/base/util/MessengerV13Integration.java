package vorga.phazeclient.base.util;

import vorga.phazeclient.implement.messenger.MessengerSession.Account;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Optional local contract test. Only the test task reads Git, never the game or an ordinary build. */
final class MessengerV13Integration {
    private static final String COMMIT = "9afac13bab1798402daaee033cce822d745dfa61";
    private static final String PACKAGE = "vorga/phazeclient/base/util/";

    static void run(Path repo, int port) throws Exception {
        Path dir = Files.createTempDirectory(Path.of("").toAbsolutePath(), "v13-");
        try {
            compile(repo, dir);
            Process legacy = start(dir, port);
            try {
                new MessengerVersionScenario(dir, port).run();
                if (!legacy.waitFor(20, TimeUnit.SECONDS) || legacy.exitValue() != 0) {
                    throw new AssertionError("The v1.3 messenger failed or did not stop");
                }
            } finally {
                if (legacy.isAlive()) legacy.destroyForcibly().waitFor();
            }
        } finally {
            // Only our unique test folder. A failed run must not leave sources for the next one.
            try (var files = Files.walk(dir)) {
                for (Path entry : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(entry);
            }
        }
    }

    private static void compile(Path repo, Path dir) throws Exception {
        Path stubs = repo.resolve("src/messengerV13/java");
        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("A JDK is required for the v1.3 fixture");
        int code = compiler.run(null, null, null,
                "--release", "21", "-proc:none", "-encoding", "UTF-8",
                "-classpath", System.getProperty("java.class.path"), "-d", dir.toString(),
                source(repo, dir, "ChatIdentity"), source(repo, dir, "PhazeHttpTransport"),
                source(repo, dir, "MessengerService"),
                stubs.resolve("VersionPeer.java").toString(), stubs.resolve("MinecraftClient.java").toString(),
                repo.resolve("src/test/java/" + PACKAGE + "MessengerVersionScenario.java").toString());
        if (code != 0) throw new AssertionError("Could not compile the v1.3 fixture, javac exit " + code);
        for (String name : List.of("MessengerService", "ChatIdentity", "PhazeHttpTransport", "VersionPeer",
                "MessengerVersionScenario")) {
            if (!Files.isRegularFile(dir.resolve(PACKAGE + name + ".class"))) {
                throw new AssertionError("Missing v1.3 class " + name);
            }
        }
    }

    private static String source(Path repo, Path dir, String name) throws IOException, InterruptedException {
        String file = name + ".java";
        Path out = dir.resolve(file);
        ProcessBuilder git = new ProcessBuilder("git", "--no-replace-objects", "show",
                COMMIT + ":src/main/java/" + PACKAGE + file).directory(repo.toFile());
        git.environment().put("GIT_NO_LAZY_FETCH", "1");
        Process process = git.redirectOutput(out.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            if (!process.waitFor(15, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IllegalStateException("Need local Phaze v1.3 history at " + COMMIT + " for " + file);
            }
            return out.toString();
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }

    private static Process start(Path dir, int port) throws IOException {
        // Use a JDK argument file to stay below the Windows command-line limit with Loom's classpath.
        Path args = dir.resolve("legacy.args");
        String cp = dir + java.io.File.pathSeparator + System.getProperty("java.class.path");
        Files.writeString(args, "-classpath \"" + cp.replace('\\', '/') + "\"\n");
        var peer = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(),
                "-Duser.home=" + dir, "@" + args, MessengerVersionScenario.class.getName(), String.valueOf(port));
        peer.environment().put("APPDATA", dir.toString());
        return peer.directory(dir.toFile()).inheritIO().start();
    }
}

/** The v1.3 fixture supplies the same tiny adapter with a legacy login and game stubs. */
final class VersionPeer {
    static final boolean LEGACY = false;
    private static Account account;

    static MessengerService open(int port) throws Exception {
        if (account == null) account = MessengerServerIntegration.account("CurrentPhaze");
        return MessengerServerIntegration.client("http://127.0.0.1:" + port, account);
    }

    static boolean ready(MessengerService client) {
        return client.isConnected() && !client.isSynchronizing();
    }
}
