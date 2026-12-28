import test from "node:test";
import assert from "node:assert/strict";
import { render, validate } from "./architecture-text.mjs";

const start = "<!-- generated:items -->";
const end = "<!-- /generated:items -->";
const blocks = { items: ["One", "Two"] };

test("only generated text is replaced, and a second run has no diff", () => {
    const text = render("Before\n" + start + "\nold\n" + end + "\nAfter", blocks);
    assert.equal(text, "Before\n" + start + "\n\nOne\n\nTwo\n\n" + end + "\nAfter");
    assert.equal(render(text, blocks), text);
});

test("missing, repeated, inverted or nested markers cannot consume handwritten sections", () => {
    for (const text of [start, end, end + start, start + start + end, start + end + end,
        start + "<!-- generated:other -->" + end]) {
        assert.throws(() => render(text, blocks), /marker pair/);
    }
});

test("local links resolve against the document and anchor ids are unique", () => {
    const doc = "docs/architecture.md";
    const tag = '<a id="abc"></a>';
    assert.deepEqual(validate(tag + "[A](#abc) [B](../build.gradle) [C](https://example.org)", doc), { anchors: 1, links: 2 });
    assert.throws(() => validate(tag + tag, doc), /Duplicate anchor/);
    assert.throws(() => validate("[A](#missing)", doc), /Missing anchor/);
    assert.throws(() => validate("[B](../missing.file)", doc), /Missing source/);
});
