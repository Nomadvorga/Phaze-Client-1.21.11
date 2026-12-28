import {
    createPrivateKey,
    createPublicKey,
    sign,
    verify,
} from "node:crypto";
import {
    existsSync,
    mkdirSync,
    readFileSync,
    writeFileSync,
} from "node:fs";
import { homedir } from "node:os";
import { registeredModules } from "./module-catalog.mjs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const projectDir = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const manifestPath = join(
    projectDir,
    "src/main/resources/phaze/module-manifest.json"
);
const signaturePath = join(
    projectDir,
    "src/main/resources/phaze/module-manifest.sig"
);
const publicKeyPath = join(
    projectDir,
    "security/manifest-ed25519-public.pem"
);

function buildManifest(clientVersion, manifestVersion) {
    const modules = registeredModules().map(({ id, name, category }) => ({ id, name, category }));
    modules.sort((a, b) => a.id.localeCompare(b.id));
    const duplicate = modules.find(
        (module, index) => index > 0 && module.id === modules[index - 1].id
    );
    if (duplicate) {
        throw new Error(`Duplicate module id: ${duplicate.id}`);
    }

    return {
        schemaVersion: 1,
        manifestVersion,
        clientVersion,
        modules,
    };
}

function encodeManifest(manifest) {
    return Buffer.from(`${JSON.stringify(manifest, null, 2)}\n`, "utf8");
}

function verifyStoredManifest() {
    if (!existsSync(manifestPath) || !existsSync(signaturePath)) {
        throw new Error(
            "Signed module manifest is missing. Run: node scripts/module-manifest.mjs sign"
        );
    }

    const payload = readFileSync(manifestPath);
    const signature = Buffer.from(
        readFileSync(signaturePath, "utf8").trim(),
        "base64"
    );
    const publicKey = createPublicKey(readFileSync(publicKeyPath, "utf8"));
    if (!verify(null, payload, publicKey, signature)) {
        throw new Error("Module manifest signature is invalid");
    }

    const stored = JSON.parse(payload.toString("utf8"));
    const expected = buildManifest(stored.clientVersion, stored.manifestVersion);
    if (JSON.stringify(stored) !== JSON.stringify(expected)) {
        throw new Error(
            "Module registry differs from the signed manifest. Re-sign it before building."
        );
    }
    process.stdout.write(
        `Verified signed manifest #${stored.manifestVersion} (schema v${stored.schemaVersion}): ${stored.modules.length} modules\n`
    );
}

function signManifest() {
    const privateKeyPath =
        process.env.PHAZE_MANIFEST_PRIVATE_KEY ??
        join(homedir(), ".phaze-signing/manifest-ed25519-private.pem");
    if (!existsSync(privateKeyPath)) {
        throw new Error(
            `Manifest private key not found at ${privateKeyPath}. ` +
                "Set PHAZE_MANIFEST_PRIVATE_KEY to its path."
        );
    }
    const clientVersion =
        process.env.PHAZE_CLIENT_VERSION ??
        process.argv[3] ??
        "1.1";
    const requestedManifestVersion = Number.parseInt(
        process.env.PHAZE_MANIFEST_VERSION ?? process.argv[4] ?? "",
        10
    );
    let previousManifestVersion = 0;
    if (existsSync(manifestPath)) {
        try {
            previousManifestVersion =
                JSON.parse(readFileSync(manifestPath, "utf8")).manifestVersion ?? 0;
        } catch {
            previousManifestVersion = 0;
        }
    }
    const manifestVersion = Number.isSafeInteger(requestedManifestVersion)
        ? requestedManifestVersion
        : previousManifestVersion + 1;
    if (manifestVersion < 1) {
        throw new Error("Manifest version must be a positive integer");
    }
    const payload = encodeManifest(buildManifest(clientVersion, manifestVersion));
    const privateKey = createPrivateKey(readFileSync(privateKeyPath, "utf8"));
    const signature = sign(null, payload, privateKey);
    mkdirSync(dirname(manifestPath), { recursive: true });
    writeFileSync(manifestPath, payload);
    writeFileSync(signaturePath, `${signature.toString("base64")}\n`);
    verifyStoredManifest();
}

const command = process.argv[2] ?? "verify";
if (command === "sign") {
    signManifest();
} else if (command === "verify") {
    verifyStoredManifest();
} else {
    throw new Error(`Unknown command "${command}" (expected sign or verify)`);
}
