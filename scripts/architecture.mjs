import { readFileSync, writeFileSync, renameSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { render, validate } from "./architecture-text.mjs";
import { registeredModules } from "./module-catalog.mjs";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const doc = resolve(root, "docs/architecture.md");
const read = path => readFileSync(resolve(root, path), "utf8");
const json = path => JSON.parse(read(path));
const literal = value => "\x60" + value + "\x60";
const escape = value => value.replaceAll("|", "\\|").replace(/[\r\n]/g, " ");
const source = (set, name) => "../src/" + set + "/java/" + name.replaceAll(".", "/") + ".java";
const link = (set, name) => "[" + name.split(".").at(-1) + "](" + source(set, name) + ")";
const table = (headers, rows) => [headers, headers.map(() => "---"), ...rows]
    .map(row => "| " + row.map(String).map(escape).join(" | ") + " |").join("\n");

function sections({ checks, suite, clients }) {
    const manifest = json("src/main/resources/phaze/module-manifest.json");
    const registry = new Map(registeredModules().map(entry => [entry.id, entry]));
    const mixins = json("src/main/resources/phaze.mixins.json");
    const hooks = ["mixins", "client", "server"].flatMap(group =>
        (mixins[group] ?? []).map(name => [group, name]));
    const tests = Object.entries(checks);
    if (!tests.length || !suite.length || !hooks.length || !registry.size) throw Error("Empty source inventory");
    for (const list of [clients, suite, hooks.map(([, name]) => name)]) {
        if (new Set(list).size !== list.length) throw Error("Duplicate test or mixin registration");
    }
    if (suite.some(name => !clients.includes(name))) throw Error("Unknown Fabric test");
    return {
        modules: [
            "В [манифесте](../src/main/resources/phaze/module-manifest.json) №" + manifest.manifestVersion +
                " зарегистрировано модулей — **" + registry.size + "**. Для поиска используйте ID. Номер слева показывает порядок в [BuiltinModules](../src/main/java/vorga/phazeclient/core/BuiltinModules.java). В профиль сохраняется ID.",
            table(["№ регистрации", "ID", "Название", "Категория", "Класс"], manifest.modules.map(module => {
                const { position, className, sourcePath } = registry.get(module.id);
                return [position, literal(module.id), module.name, module.category, "[" + className + "](../" + sourcePath + ")"];
            })),
        ],
        mixins: [
            "В [phaze.mixins.json](../src/main/resources/phaze.mixins.json) перечислено **" + hooks.length +
                "** миксинов. Выбор при запуске выполняет " + link("main", mixins.plugin) +
                ". Регистрация сама по себе не гарантирует, что инъекция сработала.",
            table(["Раздел", "Имя в конфигурации", "Исходник"], hooks.map(([group, name]) =>
                [group, literal(name), link("main", mixins.package + "." + name)])),
        ],
        checks: [
            "Число отдельных проверок Java в задаче `check` — **" + tests.length + "**. Для одного набора укажите имя задачи после `gradlew.bat`. Общие проверки артефакта, ресурсов, миксинов и документации описаны в [разделе сборки](#build).",
            table(["Задача Gradle", "Проверка"], tests.map(([task, name]) => [literal(task), link("test", name)])),
        ],
        clients: [
            "Число точек входа в полном запуске `runPackPreviewSmoke -PhudEditorCallbacks` — **" + suite.length +
                "**. Отдельные тесты могут требовать дополнительных флагов. Источник списка — [манифест стенда](../src/test/resources/fabric.mod.json).",
            table(["Тест", "Режим запуска"], clients.map(name => [link("test", name),
                suite.includes(name) ? "Общий" : "Отдельный"])),
        ],
    };
}

function main(mode, inventory) {
    if (!["check", "write"].includes(mode) || !inventory) throw Error("Run verifyArchitectureDocs or updateArchitectureDocs");
    const raw = read(doc);
    const current = raw.replaceAll("\r\n", "\n");
    const expected = render(current, sections(json(inventory)));
    const { anchors, links } = validate(expected, doc);
    if (current !== expected) {
        if (mode !== "write") throw Error("Stale architecture tables. Run gradlew updateArchitectureDocs");
        if (read(doc) !== raw) throw Error("Concurrent edit to architecture.md");
        const temp = doc + "." + process.pid + ".tmp";
        writeFileSync(temp, raw.includes("\r\n") ? expected.replaceAll("\n", "\r\n") : expected, { flag: "wx" });
        renameSync(temp, doc);
    }
    console.log("Architecture document verified: " + anchors + " anchors and " + links + " local links");
}

main(process.argv[2], process.argv[3]);
