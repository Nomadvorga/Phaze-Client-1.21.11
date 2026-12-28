// Run one isolated client scenario through the repository's Gradle wrapper, on Windows or Linux.
import { createHash } from "node:crypto";
import { execFileSync, spawnSync } from "node:child_process";
import { existsSync, mkdirSync, readdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const lock = JSON.parse(readFileSync(join(root, "scripts/client-mods.json"), "utf8"));
const profiles = {
    base: [],
    sodium: ["sodium"],
    iris: ["sodium", "iris"],
    immediatelyfast: ["sodium", "immediatelyfast"],
    exordium: ["exordium"],
    combined: Object.keys(lock),
};
const [profile, ...flags] = process.argv.slice(2);
const offline = flags.includes("--offline");
const long = flags.includes("--soak");
const full = profile === "full";
if ((!full && !Object.hasOwn(profiles, profile)) || (long && profile !== "base") ||
    flags.some(flag => !["--soak", "--offline"].includes(flag))) {
    throw Error("Expected full or " + Object.keys(profiles).join(", ") + " [--offline] [--soak only with base]");
}
const bin = tool => process.env.JAVA_HOME ? join(process.env.JAVA_HOME, "bin", tool + (process.platform === "win32" ? ".exe" : "")) : tool;
const build = join(root, "build");
const cache = join(build, "client-mods", "cache");

async function stage(id, dir) {
    const { name, url, sha512, libraries = [] } = lock[id];
    if (!/^[a-zA-Z0-9_+.\-]+\.jar$/.test(name) || !url.startsWith("https://cdn.modrinth.com/data/")) throw Error(id);
    const file = join(cache, name);
    let data;
    if (existsSync(file)) {
        data = readFileSync(file);
    } else {
        if (offline) throw Error("Missing offline fixture " + file);
        const response = await fetch(url, { signal: AbortSignal.timeout(60000) });
        if (!response.ok) throw Error("Modrinth HTTP " + response.status + " for " + id);
        data = Buffer.from(await response.arrayBuffer());
    }
    if (createHash("sha512").update(data).digest("hex") !== sha512) throw Error("Fixture checksum mismatch " + file);
    if (!existsSync(file)) writeFileSync(file, data);
    writeFileSync(join(dir, name), data);
    // Loom development runs do not load nested JARs. Extract only non-Fabric-API dependencies.
    for (const library of libraries) {
        if (!/^[a-zA-Z0-9_+.\-]+\.jar$/.test(library)) throw Error(library);
        const entry = "META-INF/jars/" + library;
        execFileSync(bin("jar"), ["xf", name, entry], { cwd: dir });
        writeFileSync(join(dir, library), readFileSync(join(dir, entry)));
    }
}

const required = full ? [] : profiles[profile];
const mods = required.join(",") || "base";
const cycles = long ? 100 : 1;
const args = ["-cp", "gradle/wrapper/gradle-wrapper.jar", "org.gradle.wrapper.GradleWrapperMain",
    "--stacktrace", "--max-workers=3", "--console=plain"];
if (offline) args.push("--offline");
if (required.length) {
    // Use a compatible remapper for these published artifacts, leaving the release toolchain pinned.
    if (required.includes("sodium")) args.push("-Ploom_version=1.17.13");
    mkdirSync(cache, { recursive: true });
    const dir = join(build, "client-mods", profile);
    mkdirSync(dir, { recursive: true });
    const allowed = required.flatMap(id => [lock[id].name, ...(lock[id].libraries ?? [])]);
    for (const file of readdirSync(dir)) {
        if (/\.jar$/i.test(file) && !allowed.includes(file)) throw Error("Unexpected fixture " + join(dir, file));
    }
    for (const id of required) await stage(id, dir);
    args.push("-PportCompatMods=" + dir);
}
if (full) args.push("runPackPreviewSmoke", "-PhudEditorCallbacks");
else args.push("runPortSmoke", "-PportExpectedMods=" + mods, "-PportReloadCycles=" + cycles);
const start = Date.now();
const result = spawnSync(bin("java"), args, { cwd: root, stdio: "inherit" });
if (result.error) throw result.error;
if (result.status !== 0) process.exit(result.status ?? 1);

// Guard against a clean early exit or a disabled gametest entry point.
const sandbox = join(build, full ? "pack-preview-client-test" : "port-smoke-client");
const log = join(sandbox, "logs/latest.log");
if (statSync(log).mtimeMs < start) throw Error("Stale " + log);
const output = readFileSync(log, "utf8");
const evidence = full ? [
    "Cosmetics preview client checks passed", "Module render parity client checks passed",
    "Boss Bar real-client integration PASSED", "HUD cached editor Fabric callback integration PASSED",
    "MSDF text state, partial-buffer cleanup and reload recovery PASSED", "HUD blur GL checks passed",
] : ["Verified optional mods: " + mods, "Port runtime mixin call sites verified",
    "Verified resource reload " + cycles + "/" + cycles, "Phaze 1.21.11 port smoke PASSED"];
if (required.includes("exordium")) evidence.push("Verified Exordium main buffer call sites");
for (const marker of evidence) if (!output.includes(marker)) throw Error("Missing " + marker + " in " + log);
console.log("Client scenario verified: " + profile + ", " + ((Date.now() - start) / 1000).toFixed(1) + "s");
