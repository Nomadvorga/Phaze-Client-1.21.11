import { existsSync, readFileSync, readdirSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawnSync } from 'node:child_process';

const project = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const main = join(project, 'src/main');
const java = join(main, 'java/vorga/phazeclient');
let checks = 0;
function check(condition, message) {
    checks++;
    if (!condition) throw new Error(message);
}
function walk(directory) {
    if (!existsSync(directory)) return [];
    return readdirSync(directory, { withFileTypes: true }).flatMap(entry =>
        entry.isDirectory() ? walk(join(directory, entry.name)) : [join(directory, entry.name)]);
}
function source(path) {
    return readFileSync(join(java, path), 'utf8');
}

// phazecosmetics was a namespace rename of the imported Pulse catalog.
for (const namespace of ['pulsecosmetics', 'phazecosmetics']) {
    check(walk(join(main, 'resources/assets', namespace)).length === 0,
        `Imported cosmetic assets remain in ${namespace}`);
}
check(walk(join(java, 'implement/cosmetics/bridge')).length === 0,
    'Imported cosmetic catalog/renderers remain');
for (const file of walk(join(main, 'java')).filter(file => file.endsWith('.java'))) {
    check(!/\b(?:pulsecosmetics|phazecosmetics)[/:.]|implement\.cosmetics\.bridge/i.test(readFileSync(file, 'utf8')),
        `Runtime still references imported cosmetics: ${relative(project, file)}`);
}

const sync = source('implement/cosmetics/CosmeticsSyncService.java');
check(!/graffiti|LEGACY_SOURCE|PhazeRemoteCosmetic/.test(sync),
    'Third-party state/graffiti synchronization remains');
check(JSON.stringify([...sync.matchAll(/sources\.add\("([^"\n]+)"\)/g)].map(match => match[1]))
    === '["phaze"]', 'Roster requests must ask only for the Phaze source');
check(sync.includes('if (!"phaze".equals(source)) continue;')
    && sync.includes('!"phaze".equals(event.get("source").getAsString())'),
    'Both query responses and pushed events must reject other sources');
check(JSON.stringify([...sync.matchAll(/request\([^,\n]+, "([^"\n]+)"/g)].map(match => match[1]).sort())
    === '["/api/cosmetics/query","/api/cosmetics/state"]', 'Unexpected cosmetic endpoint');
check(sync.includes('String apiBase = RemoteRulesService.getInstance().getApiBase();')
    && !/https?:\/\//.test(sync), 'Cosmetics must use the existing configured backend');
const events = source('base/util/PhazeEventService.java');
check(events.includes('rules.getApiBase()') && events.includes('cosmeticSources=phaze'),
    'Push events must use the configured backend and Phaze source filter');
for (const code of [sync, events]) {
    check(code.includes('setInstanceFollowRedirects(false)'),
        'Cosmetic connections must not follow redirects to another service');
}

// Check the v1.3 roster and ensure no old model archives leak into the release.
const ownRoot = join(main, 'resources/assets/phaze/cosmetics');
const ownFiles = walk(ownRoot);
const models = ownFiles.filter(file => file.endsWith('.bbmodel'));
check(models.length === 239, 'Expected 239 bundled models');
check(!ownFiles.some(file => file.endsWith('.zip')), 'Legacy model archives remain');
for (const path of models) check(readFileSync(path).length > 0, 'Empty model ' + path);
check(ownFiles.some(file => file.endsWith('captain_coat_cape.bbmodel')), 'Missing cape model');
const catalog = source('implement/cosmetics/CosmeticsCatalog.java');
const names = new Set(models.map(file => relative(join(ownRoot,'models'), file)));
for (const [,kind,id,file] of catalog.matchAll(/(new Definition|bundled)\(0x[0-9a-f]+, "([^"]+)"(?:, "([^"]+)")?/gi)) {
    const name = kind === 'bundled' ? id + '.bbmodel' : file;
    check(names.delete(name), 'Unresolved or duplicate model ' + name);
}
check(!names.size, 'Unlisted models: ' + [...names].join(', '));
const build = readFileSync(join(project, 'build.gradle'), 'utf8');
for (const path of ['assets/pulsecosmetics/**', 'assets/phazecosmetics/**',
    'vorga/phazeclient/implement/cosmetics/bridge/**']) {
    check(build.includes(`'${path}'`), `Archives must exclude stale imported output: ${path}`);
}

// Optional artifact audit after the coordinated build:
// node scripts/verify-phaze-cosmetics.mjs --jar build/libs/<release>.jar
if (process.argv[2] === '--jar') {
    check(Boolean(process.argv[3]), 'Supply the release jar after --jar');
    const jar = resolve(process.argv[3]);
    const listed = spawnSync('jar', ['tf', jar], { encoding: 'utf8', windowsHide: true });
    check(!listed.error && listed.status === 0, `Cannot inspect jar: ${listed.error?.message ?? listed.stderr}`);
    const entries = new Set(listed.stdout.split(/\r?\n/));
    check([...entries].every(path => !/pulsecosmetics|phazecosmetics|implement\/cosmetics\/bridge\//i.test(path)),
        'Release jar contains imported cosmetic assets/classes');
    for (const file of ownFiles) {
        const path = relative(join(main, 'resources'), file).replaceAll('\\', '/');
        check(entries.has(path), `Release jar dropped Phaze content: ${path}`);
    }
}
console.log(`Phaze cosmetic isolation checks passed (${checks}; sources, assets, backend${process.argv[2] === '--jar' ? ', release jar' : ''})`);
