// A single desktop owns the display and the Gradle run directories. Keep the runs sequential.
export function scenarios(argv, combined) {
    const profiles = {
        full: [],
        base: [],
        exordium: ["exordium"],
        sodium: ["sodium"],
        iris: ["sodium", "iris"],
        immediatelyfast: ["sodium", "immediatelyfast"],
        combined,
    };
    const [name, ...flags] = argv;
    const soak = flags.includes("--soak");
    if ((name !== "all" && !Object.hasOwn(profiles, name)) || (soak && name === "full")
            || flags.some(flag => !["--soak", "--offline"].includes(flag))) {
        throw Error("Expected all or " + Object.keys(profiles).join(", ") + " [--offline] [--soak except with full]");
    }
    const plan = name === "all" ? Object.keys(profiles) : [name];
    if (soak && name === "all") plan.push("base");
    return plan.map((profile, i) => {
        const cycles = soak && i === plan.length - 1 ? 100 : 1;
        return { profile, required: profiles[profile], cycles, id: cycles > 1 ? profile + "-soak" : profile };
    });
}

const fullEvidence = [
    "Diamond armor first-load client regression passed", "Startup cache client checks passed",
    "Panorama texture lifecycle checks passed", "Main-menu update notice client checks passed",
    "Basic Color Correction native client checks passed", "Hotbar selection client checks passed",
    "3D Skins GPU parity passed", "Module render parity client checks passed", "Discord RPC client checks passed",
    "Full logging client checks PASSED", "Native mixed GUI stream client checks passed",
    "Messenger viewport pixel checks passed", "Cosmetics menu replay passed", "Cosmetics preview client checks passed",
    "Cosmetics Steve cards passed", "Pack preview client smoke PASSED", "Glint client smoke PASSED",
    "Low health client regressions PASSED", "Settings label client checks PASSED",
    "Uniform 23.5-pixel setting row client checks PASSED", "Low health real-world overlay integration PASSED",
    "Rounded outline half-pixel clip checks PASSED", "Settings fade pixel checks PASSED: adapter-parent",
    "Top-tab routing client checks PASSED", "Module card geometry/pixel/input checks PASSED",
    "Texture filtering GL checks passed", "Loading overlay startup/reload MSDF/rounded pixels/phase visibility/lifecycle checks PASSED",
    "Custom GUI cursor scope real-client integration PASSED", "HUD 3x real-client visual integration PASSED",
    "Boss Bar real-client integration PASSED", "MSDF text state, partial-buffer cleanup and reload recovery PASSED",
    "HUD cached editor Fabric callback integration PASSED", "PaperDoll client test finished",
    "HUD transformed replay GL checks passed", "HUD/2D GL render safety checks passed", "HUD blur GL checks passed",
];

// A Gradle exit code of zero is also possible when the test mod never ran.
export function verifyClientLog({ profile, required, cycles }, log) {
    const lines = log.split(/\r?\n/).map(line => line.split("[STDOUT]: ").at(-1));
    if (profile === "full") {
        const missing = fullEvidence.filter(marker => !lines.some(line => line.startsWith(marker)));
        if (missing.length) throw Error("Missing full-client evidence: " + missing.join(", "));
        return fullEvidence.length;
    }
    const expected = "Verified optional mods: " + (required.join(",") || "base");
    const mods = lines.filter(line => line.startsWith("Verified optional mods: "));
    if (mods.length !== 1 || mods[0] !== expected) throw Error("Expected " + expected + ", got " + mods.join(", "));
    const checks = ["Port runtime mixin call sites verified", "Phaze 1.21.11 port smoke PASSED"];
    if (required.includes("exordium")) checks.push("Verified Exordium main buffer call sites");
    for (const marker of checks) if (!lines.some(line => line.startsWith(marker))) throw Error("Missing " + marker);
    const reloads = lines.filter(line => line.startsWith("Verified resource reload "));
    if (reloads.length !== cycles || reloads.some((line, i) => line !== "Verified resource reload " + (i + 1) + "/" + cycles)) {
        throw Error("Expected " + cycles + " ordered resource reloads, got " + reloads.length);
    }
    return 1 + checks.length + cycles;
}
