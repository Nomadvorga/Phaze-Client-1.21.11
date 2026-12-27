// node scripts/compare-hud.mjs old/results.json [other old reports...] -- new/results.json [...]
import { readFileSync } from 'node:fs';
import assert from 'node:assert/strict';

const args = process.argv.slice(2);
const split = args.indexOf('--');
assert(split > 0 && split < args.length - 1, 'Pass baseline reports, -- and candidate reports');
const reports = [...args.slice(0, split), ...args.slice(split + 1)].map(file => JSON.parse(readFileSync(file, 'utf8')));
const reference = reports[0];
const order = ['off', 'both_x1', 'off', 'both_x1', 'off', 'both_x1', 'off', 'chat-off', 'chat-both_x1', 'chat-off'];
const runs = new Set();
const ordered = list => [...list].sort();
const values = (rows, key) => rows.map(row => row[key]);
const median = numbers => {
    const sorted = [...numbers].sort((a,b) => a-b);
    const mid = Math.floor(sorted.length / 2);
    return sorted.length % 2 ? sorted[mid] : (sorted[mid-1] + sorted[mid]) / 2;
};

function validate(report, index) {
    const name = report.variant;
    assert(report.runId && !runs.has(report.runId), 'Missing or repeated run ID');
    runs.add(report.runId);
    assert.equal(report.status, 'complete', name);
    assert.deepEqual(report.caseOrder, order, name);
    assert.equal(report.cases.length, order.length, name);
    for (const key of ['schemaVersion', 'pair', 'scene', 'worldSeed', 'measurement', 'fpsFormula', 'availableProcessors', 'javaVersion', 'maxHeapBytes', 'os', 'mods',
            'glVendor', 'glRenderer', 'glVersion', 'resourcePacks', 'fabricGametestTickSynchronization', 'networkSynchronizerDisabled']) {
        assert.deepEqual(report[key], reference[key], name + ' differs in ' + key);
    }
    return report.cases.map((c, i) => {
        const tag = name + ' #' + (i+1);
        const d = c.diagnostics;
        const ref = reference.cases[i];
        const off = order[i].endsWith('off');
        assert.equal(c.profileFilename, 'engine-' + order[i], tag);
        if (index >= split || d.checkedHudModuleCount !== undefined) assert.equal(d.checkedHudModuleCount, 43, tag + ' HUD module count');
        if (index >= split || c.hudWidgetsOffControl !== undefined) assert.equal(c.hudWidgetsOffControl, off, tag + ' control flag');
        assert(c.actualWarmupSeconds >= c.requestedWarmupSeconds
            && c.actualSampleSeconds >= c.requestedSampleSeconds && d.actualSeconds >= c.requestedDiagnosticSeconds
            && Number.isFinite(c.p99FrameMs) && c.p99FrameMs > 0, tag + ' incomplete window');
        assert(c.status === 'complete' && c.validForComparison && c.sampleCount > 0 && c.meanFrameMs > 0
            && Number.isSafeInteger(c.sampleCount) && Math.abs(c.fps - c.sampleCount / c.actualSampleSeconds) < 1e-6
            && Math.abs(c.fps * c.meanFrameMs - 1000) < 1e-6, tag);
        for (const key of ['chat', 'effect', 'hudScale', 'background', 'border', 'blurRadius', 'cornerRounding',
                'requestedWarmupSeconds', 'requestedSampleSeconds', 'requestedDiagnosticSeconds']) {
            assert.equal(c[key], ref[key], tag + ' differs in ' + key);
        }
        assert.deepEqual(ordered(c.loadedEnabledWidgets), ordered(ref.loadedEnabledWidgets), tag + ' panels');
        assert.deepEqual(ordered(d.missingOrOffscreenWidgets), ordered(ref.diagnostics.missingOrOffscreenWidgets), tag + ' bounds');
        assert.equal(c.loadedEnabledWidgetCount, off ? 0 : 40, tag + ' panel count');
        for (const list of [c.loadedEnabledWidgets, c.additionalEnabledModules]) {
            assert.equal(new Set(list).size, list.length, tag + ' duplicate module');
        }
        assert.equal(c.loadedEnabledWidgets.length, c.loadedEnabledWidgetCount, tag);
        assert.equal(c.chat, order[i].startsWith('chat-'), tag);
        assert.deepEqual([c.hudScale, c.background, c.border, c.blurRadius, c.cornerRounding],
            off ? [1, false, false, 0, 0] : [1, true, true, 12, 5], tag + ' effects');
        const expected = off ? ['themes'] : ['themes', 'horse_stats_hud', 'tab_hud', 'animations'];
        // The old benchmark kept the retired frequency module enabled only during active scenes.
        if (!off && index < split && c.additionalEnabledModules.includes('hudoptimizer')) expected.push('hudoptimizer');
        assert.deepEqual(ordered(c.additionalEnabledModules), ordered(expected), tag + ' unexpected workload');
        const group = index < split ? reference : reports[split];
        assert.deepEqual(ordered(c.additionalEnabledModules), ordered(group.cases[off ? 0 : 1].additionalEnabledModules), tag + ' modules');
        const visible = d.widgets.filter(w => w.intersectsFramebuffer).map(w => w.module);
        assert.equal(visible.length, d.observedWidgetCount, tag + ' observed count');
        assert.deepEqual(ordered([...visible, ...d.missingOrOffscreenWidgets]), ordered(c.loadedEnabledWidgets), tag + ' visible set');
        for (const [count, rate] of [[d.batchCaptures, d.batchCapturesPerSecond], [d.hudBlurWorldSnapshots, d.hudBlurWorldSnapshotsPerSecond]]) {
            assert(Math.abs(rate - count / d.actualSeconds) < 1e-6, tag + ' inconsistent rate');
        }
        const calls = section => d.cpuWallTime.find(x => x.section === section).calls;
        assert(calls('renderFrame') > 0, tag + ' missing frame hook');
        if (off) {
            assert.deepEqual(ordered(c.additionalEnabledModules), ordered(ref.additionalEnabledModules), tag + ' controls');
            for (const v of [c.loadedEnabledWidgets.length, d.observedWidgetCount, d.successfulBatchCommits, d.batchCaptures,
                    d.aggregateChildCaptures, d.capturedGuiSubmissions, d.successfulWorldInputs, d.hudBlurWorldSnapshots, calls('renderHudInternal'), calls('batchBlit')]) {
                assert.equal(v, 0, tag + ' expected empty HUD');
            }
        } else {
            assert(visible.length > 0 && d.batchCaptures > 0 && d.hudBlurWorldSnapshots > 0, tag);
            assert(d.capturedGuiSubmissions > 0 && Math.abs(d.guiSubmissionsPerBatchCapture - d.capturedGuiSubmissions / d.batchCaptures) < 1e-6, tag + ' GUI submissions');
        }
        return c;
    });
}

const cases = reports.map(validate);
function summarize(first, last, positions) {
    const pairs = [];
    for (let i = first; i < last; i++) {
        const rows = cases[i];
        for (const pos of positions) {
            const [left, on, right] = rows.slice(pos-1, pos+2);
            const offFps = (left.fps + right.fps) / 2;
            const addedMs = on.meanFrameMs - (left.meanFrameMs + right.meanFrameMs) / 2;
            pairs.push({run: reports[i].variant, before: left.fps, after: right.fps, offFps, onFps: on.fps,
                lossFps: offFps - on.fps, lossPercent: 100 * (1 - on.fps / offFps), addedMs, p99Ms: on.p99FrameMs,
                guiPerCapture: on.diagnostics.guiSubmissionsPerBatchCapture,
                hudHz: on.diagnostics.batchCapturesPerSecond, blurHz: on.diagnostics.hudBlurWorldSnapshotsPerSecond});
        }
    }
    const medians = Object.fromEntries(Object.keys(pairs[0]).filter(key => key !== 'run').map(key => [key, median(values(pairs,key))]));
    return {additionalModules: cases[first][1].additionalEnabledModules, medians, pairs};
}

const output = {};
for (const [mode, positions] of Object.entries({world:[1,3,5], chat:[8]})) {
    const baseline = summarize(0, split, positions);
    const candidate = summarize(split, cases.length, positions);
    const a = baseline.medians, b = candidate.medians;
    output[mode] = {baseline, candidate, gainFps: b.onFps - a.onFps, gainPercent: (b.onFps/a.onFps - 1)*100,
        offDeltaFps: b.offFps - a.offFps, savedMs: a.addedMs - b.addedMs};
}
console.log(JSON.stringify(output, null, 2));
