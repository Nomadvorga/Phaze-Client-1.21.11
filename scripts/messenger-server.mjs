// Optional local integration. Load only the server's test adapter, without its deployment entrypoint.
import { readdirSync, readFileSync } from "node:fs";
import { join, resolve } from "node:path";
import { pathToFileURL } from "node:url";
import { randomUUID } from "node:crypto";

const root = resolve(process.argv[2]);
const { loadTestModule } = await import(pathToFileURL(join(root, "scripts/test-support.mjs")));
const { serve, buildApp, SqliteDatabase, closeChatConnections } = await loadTestModule(`
    export { serve } from "@hono/node-server";
    export { buildApp } from "./functions/_lib/app";
    export { SqliteDatabase } from "./server/sqlite";
    export { closeChatConnections } from "./functions/_lib/chatEvents";
`);
const DB = new SqliteDatabase({ path: ":memory:" });
const directory = join(root, "migrations");
for (const name of readdirSync(directory).filter(n => n.endsWith(".sql")).sort()) {
    DB.handle.transaction(() => DB.handle.exec(readFileSync(join(directory, name), "utf8")))();
}
const env = { DB, JWT_SECRET: randomUUID(), ADMIN_PASSWORD_HASH: "unused", EDGE_RATE_LIMIT_BACKEND: "off" };
const app = buildApp();
const server = serve({
    hostname: "127.0.0.1",
    port: 0,
    fetch: request => new URL(request.url).pathname.startsWith("/api/chat/")
        ? app.fetch(request, env)
        : new Response(null, { status: 404 }),
}, address => console.log("PHAZE_PORT=" + address.port));

// EOF also closes this process when its Java parent is interrupted.
process.stdin.once("end", () => {
    closeChatConnections();
    server.close(() => DB.close());
    server.closeAllConnections();
});
process.stdin.resume();
