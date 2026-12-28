import { readFileSync, readdirSync } from "node:fs";
import { basename, dirname, join, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const projectDir = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const sourceRoot = join(
    projectDir,
    "src/main/java/vorga/phazeclient/implement/features/modules"
);
const registrySource = join(
    projectDir,
    "src/main/java/vorga/phazeclient/core/BuiltinModules.java"
);

function walk(directory) {
    return readdirSync(directory, { withFileTypes: true }).flatMap((entry) =>
        entry.isDirectory()
            ? walk(join(directory, entry.name))
            : [join(directory, entry.name)]
    );
}

function extractRegisteredClassNames() {
    const source = readFileSync(registrySource, "utf8");
    const names = [
        ...source.matchAll(
            /registry\.register\((?:[\w.]+\.)?([A-Za-z0-9_]+)\.getInstance\(\)\)/g
        ),
    ].map((match) => match[1]);
    if (!names.length || names.length !== (source.match(/registry\.register\s*\(/g) ?? []).length) {
        throw new Error("Unexpected registration syntax in BuiltinModules.java");
    }
    if (new Set(names).size !== names.length) throw new Error("Duplicate module registration");
    return names;
}

function normalizeIdentifier(raw) {
    const localized = raw.match(/^module\.(.+)\.name$/);
    return (localized ? localized[1] : raw).toLowerCase();
}

// Share the source lookup with the documentation tool, keeping the signed payload unchanged.
export function registeredModules() {
    const moduleFiles = walk(sourceRoot).filter((file) => file.endsWith(".java"));
    const byClassName = new Map(
        moduleFiles.map((file) => [basename(file, ".java"), file])
    );

    return extractRegisteredClassNames().map((className, index) => {
        const file = byClassName.get(className);
        if (!file) {
            throw new Error(`Registered module ${className} has no source file`);
        }
        const source = readFileSync(file, "utf8");
        const extendsMatch = source.match(
            /class\s+[A-Za-z0-9_]+\s+extends\s+([A-Za-z0-9_]+)/
        );
        const superMatch = source.match(/super\s*\(([\s\S]{0,500}?)\);/);
        if (!superMatch) {
            throw new Error(`Cannot locate constructor super(...) for ${className}`);
        }
        const args = superMatch[1];
        const strings = [
            ...args.matchAll(/"([^"\\]*(?:\\.[^"\\]*)*)"/g),
        ].map((match) => match[1]);
        if (strings.length === 0) {
            throw new Error(`Cannot locate module id for ${className}`);
        }
        const explicitCategory = args.match(/ModuleCategory\.([A-Z_]+)/)?.[1];
        const parentClass = extendsMatch?.[1] ?? "";
        const category =
            explicitCategory ??
            (parentClass === "RectHudModule"
                ? "HUD"
                : basename(dirname(file)).toUpperCase());

        return {
            className, position: index + 1, sourcePath: relative(projectDir, file).replaceAll("\\", "/"),
            id: normalizeIdentifier(strings[0]),
            name: strings[1] ?? strings[0],
            category,
        };
    });
}
