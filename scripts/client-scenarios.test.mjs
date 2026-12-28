import test from "node:test";
import assert from "node:assert/strict";
import { scenarios, verifyClientLog } from "./client-scenarios.mjs";

const mods = ["sodium", "iris", "immediatelyfast", "exordium"];

test("all uses separate runs and never replaces the normal base test with the soak", () => {
    const plan = scenarios(["all", "--offline", "--soak"], mods);
    assert.deepEqual(plan.map(c => c.id), ["full", "base", "exordium", "sodium", "iris", "immediatelyfast", "combined", "base-soak"]);
    assert.equal(plan.at(-1).cycles, 100);
    assert.deepEqual(plan.at(-2).required, mods);
    assert.equal(scenarios(["all"], mods).length, 7);
    assert.equal(scenarios(["base", "--soak"], mods).length, 1);
    assert.deepEqual(scenarios(["combined", "--soak"], mods),
        [{ id: "combined-soak", profile: "combined", required: mods, cycles: 100 }]);
    for (const args of [[], ["other"], ["toString"], ["full", "--soak"], ["base", "--typo"]]) {
        assert.throws(() => scenarios(args, mods), /Expected/);
    }
});

test("a fresh but incomplete log or a longer mod prefix cannot pass", () => {
    const [scenario] = scenarios(["sodium"], mods);
    const output = ["Verified optional mods: sodium", "Port runtime mixin call sites verified, sodium=true, iris=false",
        "Verified resource reload 1/1", "Phaze 1.21.11 port smoke PASSED"].map(s => "[STDOUT]: " + s).join("\r\n");
    assert.equal(verifyClientLog(scenario, output), 4);
    assert.throws(() => verifyClientLog(scenario, output.replace("sodium", "sodium,iris")), /optional mods/);
    assert.throws(() => verifyClientLog(scenario, output.replace("1/1", "1/100")), /ordered/);
    assert.throws(() => verifyClientLog(scenarios(["full"], mods)[0], output), /Cosmetics menu replay/);
    assert.throws(() => verifyClientLog(scenarios(["exordium"], mods)[0], output.replace("sodium", "exordium")), /main buffer/);
});

test("check every reload, including missing or duplicate intermediate steps", () => {
    const [scenario] = scenarios(["base", "--soak"], mods);
    const output = ["Verified optional mods: base", "Port runtime mixin call sites verified",
        ...Array.from({ length: 100 }, (_, i) => "Verified resource reload " + (i + 1) + "/100"),
        "Phaze 1.21.11 port smoke PASSED"].join("\n");
    assert.equal(verifyClientLog(scenario, output), 103);
    assert.throws(() => verifyClientLog(scenario, output.replace("51/100", "50/100")), /ordered/);
    assert.throws(() => verifyClientLog(scenario, output.replace("Verified resource reload 13/100", "")), /ordered/);
});
