import { statSync } from "node:fs";
import { dirname, resolve } from "node:path";

export function render(text, blocks) {
    for (const [id, paragraphs] of Object.entries(blocks)) {
        const begin = "<!-- generated:" + id + " -->";
        const end = "<!-- /generated:" + id + " -->";
        const start = text.indexOf(begin);
        const stop = text.indexOf(end);
        if (start < 0 || stop < start || start !== text.lastIndexOf(begin) || stop !== text.lastIndexOf(end)
            || text.slice(start + begin.length, stop).includes("<!-- generated:")) {
            throw Error("Expected a unique, ordered marker pair for " + id);
        }
        text = text.slice(0, start + begin.length) + "\n\n" + paragraphs.join("\n\n") + "\n\n" + text.slice(stop);
    }
    return text;
}

export function validate(text, doc) {
    const ids = new Set();
    for (const [, id] of text.matchAll(/<a id="([^"]+)"/g)) {
        if (ids.has(id)) throw Error("Duplicate anchor #" + id);
        ids.add(id);
    }
    let links = 0;
    for (const [, url] of text.matchAll(/\]\(([^)\s]+)\)/g)) {
        if (url.startsWith("#")) {
            if (!ids.has(url.slice(1))) throw Error("Missing anchor " + url);
        } else if (/^\.\.?\//.test(url)) {
            const path = resolve(dirname(doc), decodeURIComponent(url.split("#")[0]));
            if (!statSync(path, { throwIfNoEntry: false })) throw Error("Missing source " + url);
        } else continue;
        links++;
    }
    return { anchors: ids.size, links };
}
