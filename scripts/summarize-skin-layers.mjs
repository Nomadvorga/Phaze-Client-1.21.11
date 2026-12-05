import { readFileSync, writeFileSync, existsSync } from 'node:fs';
import { resolve, join } from 'node:path';

// Observations are synthetic public-API/vanilla-renderer outputs, not reference code.
const directory = resolve(process.argv[2] ?? 'build/reports/skin-layers');
const read = name => existsSync(join(directory, name)) ? JSON.parse(readFileSync(join(directory, name), 'utf8')) : null;
const api = read('api-observations.json');
const summary = { reference: '3D Skin Layers 1.11.4 / Fabric / Minecraft 1.21.11', api: api && {
  cases: api.length, passed: api.filter(c => c.sameRaw).length,
  failed: api.filter(c => !c.sameRaw).map(c => ({ shape: c.shape, pattern: c.pattern, pivot: c.pivot }))
}, gpuReference: read('gpu-results-reference.json'), gpuRuntime: read('gpu-results-runtime.json'), runtime: [] };
for (let pattern = 0; pattern < 4; pattern++) for (const slim of [false, true]) {
  const reference = read(`runtime-${pattern}-${slim}.json`), actual = read(`phaze-runtime-${pattern}-${slim}.json`);
  if (!reference || !actual) continue;
  for (const [name, draws] of Object.entries(reference)) {
    const other = actual[name] ?? [];
    const counts = list => list.reduce((result, draw) => {
      result[draw.pipeline] = (result[draw.pipeline] ?? 0) + draw.vertices.length; return result;
    }, {});
    summary.runtime.push({ pattern, slim, name, referenceVertices: draws.reduce((n, d) => n + d.vertices.length, 0),
      actualVertices: other.reduce((n, d) => n + d.vertices.length, 0), referencePipelines: counts(draws), actualPipelines: counts(other) });
  }
}
summary.runtimeDifferences = read('runtime-differences.json');
writeFileSync(join(directory, 'comparison-summary.json'), JSON.stringify(summary, null, 2) + '\n');
console.log(JSON.stringify({ api: summary.api, gpuReference: summary.gpuReference && {
  cases: summary.gpuReference.scenarios, differences: summary.gpuReference.differences, maxDifference: summary.gpuReference.maxDifference
}, gpuRuntime: summary.gpuRuntime && {
  cases: summary.gpuRuntime.scenarios, differences: summary.gpuRuntime.differences, maxDifference: summary.gpuRuntime.maxDifference
}, runtimeCases: summary.runtime.length, runtimeDifferences: summary.runtimeDifferences?.length ?? null }, null, 2));
