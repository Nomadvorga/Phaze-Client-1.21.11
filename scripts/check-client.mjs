// Run isolated client scenarios through the repository's Gradle wrapper, on Windows.
import { createHash } from "node:crypto";
import { execFileSync, spawnSync } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { scenarios, verifyClientLog } from "./client-scenarios.mjs";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const lock = JSON.parse(readFileSync(join(root, "scripts/client-mods.json"), "utf8"));
const argv = process.argv.slice(2);
const plan = scenarios(argv, Object.keys(lock));
const offline = argv.includes("--offline");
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

const reports = join(build, "reports", "client-scenarios");
mkdirSync(reports, { recursive: true });
const report = mkdtempSync(join(reports, "run-"));
console.log("Client logs: " + report);
for (const scenario of plan) {
    const { id, profile, required, cycles } = scenario;
    console.log("Starting client scenario: " + id);
    const full = profile === "full";
    const mods = required.join(",") || "base";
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
    const sandbox = join(build, full ? "pack-preview-client-test" : "port-smoke-client");
    const log = join(sandbox, "logs/latest.log");
    const fresh = existsSync(log) && statSync(log).mtimeMs >= start;
    const output = fresh ? readFileSync(log, "utf8") : "";
    if (fresh) writeFileSync(join(report, id + ".log"), output, { flag: "wx" });
    if (result.status !== 0) throw Error(id + " failed: " + (result.signal ?? result.status));
    if (!fresh) throw Error("Missing or stale " + log);
    const evidence = verifyClientLog(scenario, output);
    const seconds = ((Date.now() - start) / 1000).toFixed(1);
    console.log("Client scenario verified: " + id + ", " + seconds + "s, " + evidence + " log checks");
}
console.log("Client scenarios passed: " + plan.length + "/" + plan.length);
