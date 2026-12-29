import assert from "node:assert/strict";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { afterEach, beforeEach, test } from "node:test";
import { PenpotApiClient, PenpotApiError } from "./PenpotApiClient";

interface RecordedRequest {
    method?: string;
    url?: string;
    headers: IncomingMessage["headers"];
    body: string;
}

let stubServer: Server;
let apiUri: string;
let exporterUri: string;
let lastRequest: RecordedRequest;
let respond: (res: ServerResponse) => void;

beforeEach(async () => {
    lastRequest = undefined as unknown as RecordedRequest;
    stubServer = createServer((req, res) => {
        let body = "";
        req.setEncoding("utf8");
        req.on("data", (chunk) => (body += chunk));
        req.on("end", () => {
            lastRequest = { method: req.method, url: req.url, headers: req.headers, body };
            respond(res);
        });
    });
    await new Promise<void>((resolve) => stubServer.listen(0, "127.0.0.1", resolve));
    const { port } = stubServer.address() as AddressInfo;
    apiUri = `http://127.0.0.1:${port}`;
    exporterUri = apiUri;
});

afterEach(async () => {
    await new Promise<void>((resolve, reject) => stubServer.close((error) => (error ? reject(error) : resolve())));
});

function transitResponse(res: ServerResponse, status: number, body: string): void {
    res.writeHead(status, { "content-type": "application/transit+json" });
    res.end(body);
}

test("call sends Authorization Token header and transit keyword keys", async () => {
    respond = (res) => transitResponse(res, 200, "{}");
    const client = new PenpotApiClient(apiUri, exporterUri);
    const projectId = "11111111-1111-1111-1111-111111111111";

    await client.call("abc", "get-project-files", { projectId });

    assert.equal(lastRequest.method, "POST");
    assert.equal(lastRequest.url, "/api/rpc/command/get-project-files");
    assert.equal(lastRequest.headers.authorization, "Token abc");
    assert.equal(lastRequest.headers["content-type"], "application/transit+json");
    assert.ok(lastRequest.body.includes("~:project-id"), lastRequest.body);
    assert.ok(lastRequest.body.includes(projectId), lastRequest.body);
});

test("call converts nested camelCase keys to kebab-case Transit keywords", async () => {
    respond = (res) => transitResponse(res, 200, "{}");
    const client = new PenpotApiClient(apiUri, exporterUri);

    await client.call("abc", "mcp-apply-design-ops", {
        fileId: "11111111-1111-1111-1111-111111111111",
        expectedRevn: 3,
        ops: [{ op: "add-board", pageId: "22222222-2222-2222-2222-222222222222" }],
    });

    assert.ok(lastRequest.body.includes("~:file-id"), lastRequest.body);
    assert.ok(lastRequest.body.includes("~:expected-revn"), lastRequest.body);
    assert.ok(lastRequest.body.includes("~:page-id"), lastRequest.body);
});

test("call maps backend error to PenpotApiError", async () => {
    respond = (res) =>
        transitResponse(
            res,
            400,
            '{"~:type":"~:validation","~:code":"~:not-found","~:hint":"x","~:explain":{"~:missing":["id"]}}'
        );
    const client = new PenpotApiClient(apiUri, exporterUri);

    await assert.rejects(
        () => client.call("abc", "get-project-files", {}),
        (error: unknown) => {
            assert.ok(error instanceof PenpotApiError);
            assert.equal(error.type, "validation");
            assert.equal(error.code, "not-found");
            assert.equal(error.hint, "x");
            assert.deepEqual(error.explain, { missing: ["id"] });
            const text = String(error);
            assert.ok(text.includes("type=validation"), text);
            assert.ok(text.includes("code=not-found"), text);
            assert.ok(text.includes("hint=x"), text);
            assert.ok(text.includes('"missing":["id"]'), text);
            return true;
        }
    );
});

test("call normalizes transit response", async () => {
    respond = (res) =>
        transitResponse(res, 200, '{"~:id":"~u11111111-1111-1111-1111-111111111111","~:name":"Demo","~:revn":1}');
    const client = new PenpotApiClient(apiUri, exporterUri);

    const result = await client.call<Record<string, unknown>>("abc", "get-file-info", {
        id: "11111111-1111-1111-1111-111111111111",
    });

    assert.deepEqual(result, {
        id: "11111111-1111-1111-1111-111111111111",
        name: "Demo",
        revn: 1,
    });
    assert.equal(Object.getPrototypeOf(result), Object.prototype);
});

test("call normalizes nested keyword values, sets and uuids", async () => {
    respond = (res) =>
        transitResponse(
            res,
            200,
            '{"~:files":["^ ","~:id","~u11111111-1111-1111-1111-111111111111","~:type","~:penpot-file"],"~:tags":["~#set",["~:a","~:b"]]}'
        );
    const client = new PenpotApiClient(apiUri, exporterUri);

    const result = await client.call<Record<string, unknown>>("abc", "get-profile", {});

    assert.deepEqual(result, {
        files: { id: "11111111-1111-1111-1111-111111111111", type: "penpot-file" },
        tags: ["a", "b"],
    });
});

test("call parses SSE responses and returns the end event payload", async () => {
    const body = [
        "event: progress",
        'data: {"~:file-id":"~u11111111-1111-1111-1111-111111111111","~:index":1,"~:total":1}',
        "",
        "event: end",
        'data: {"~#set":["~u22222222-2222-2222-2222-222222222222"]}',
        "",
        "",
    ].join("\n");
    respond = (res) => {
        res.writeHead(200, { "content-type": "text/event-stream;charset=UTF-8" });
        res.end(body);
    };
    const client = new PenpotApiClient(apiUri, exporterUri);

    const result = await client.call<unknown>("abc", "restore-deleted-team-files", {
        teamId: "11111111-1111-1111-1111-111111111111",
        ids: ["22222222-2222-2222-2222-222222222222"],
    });

    assert.equal(lastRequest.url, "/api/rpc/command/restore-deleted-team-files");
    assert.deepEqual(result, ["22222222-2222-2222-2222-222222222222"]);
});

test("call detects SSE from event/data lines and maps error events to PenpotApiError", async () => {
    respond = (res) => {
        res.writeHead(200, { "content-type": "text/plain" });
        res.end('event: error\ndata: {"~:type":"~:validation","~:code":"~:not-found","~:hint":"File not found"}\n\n');
    };
    const client = new PenpotApiClient(apiUri, exporterUri);

    await assert.rejects(
        () => client.call("abc", "permanently-delete-team-files", {}),
        (error: unknown) => {
            assert.ok(error instanceof PenpotApiError);
            assert.equal(error.type, "validation");
            assert.equal(error.code, "not-found");
            assert.equal(error.hint, "File not found");
            assert.equal(error.status, 200);
            return true;
        }
    );
});

test("exportShapes encodes cmd and export types as transit keywords", async () => {
    respond = (res) => transitResponse(res, 200, "{}");
    const client = new PenpotApiClient(apiUri, exporterUri);

    await client.exportShapes("abc", {
        cmd: "export-shapes",
        wait: true,
        isWasm: true,
        exports: [
            {
                fileId: "11111111-1111-1111-1111-111111111111",
                pageId: "22222222-2222-2222-2222-222222222222",
                objectId: "33333333-3333-3333-3333-333333333333",
                type: "png",
                scale: 1,
                suffix: "",
                name: "shot",
            },
        ],
    });

    assert.equal(lastRequest.method, "POST");
    assert.equal(lastRequest.url, "/api/export");
    assert.equal(lastRequest.headers.authorization, "Token abc");
    assert.ok(lastRequest.body.includes("~:cmd"), lastRequest.body);
    assert.ok(lastRequest.body.includes("~:export-shapes"), lastRequest.body);
    assert.ok(lastRequest.body.includes("~:is-wasm"), lastRequest.body);
    assert.ok(lastRequest.body.includes("~:type"), lastRequest.body);
    assert.ok(lastRequest.body.includes("~:png"), lastRequest.body);
});

test("captureUrl posts transit keywords to the exporter capture endpoint and normalizes response", async () => {
    respond = (res) =>
        transitResponse(
            res,
            200,
            '{"~:uri":"http://localhost:9001/assets/by-id/abc","~:width":1280,' +
                '"~:height":900,"~:mime-type":"image/png"}'
        );
    const client = new PenpotApiClient(apiUri, exporterUri);

    const result = await client.captureUrl("abc", {
        url: "https://example.com/page",
        viewportWidth: 1280,
        viewportHeight: 900,
        fullPage: true,
    });

    assert.equal(lastRequest.method, "POST");
    assert.equal(lastRequest.url, "/api/export/capture");
    assert.equal(lastRequest.headers.authorization, "Token abc");
    assert.equal(lastRequest.headers["content-type"], "application/transit+json");
    assert.ok(lastRequest.body.includes('"~:url","https://example.com/page"'), lastRequest.body);
    assert.ok(lastRequest.body.includes('"~:viewport-width",1280'), lastRequest.body);
    assert.ok(lastRequest.body.includes('"~:viewport-height",900'), lastRequest.body);
    assert.ok(lastRequest.body.includes('"~:full-page?",true'), lastRequest.body);
    assert.deepEqual(result, {
        uri: "http://localhost:9001/assets/by-id/abc",
        width: 1280,
        height: 900,
        mimeType: "image/png",
    });
});

test("captureUrl maps exporter errors to PenpotApiError naming the exporter", async () => {
    respond = (res) =>
        transitResponse(
            res,
            400,
            '{"~:type":"~:validation","~:code":"~:invalid-url","~:hint":"url must be an absolute http or https url"}'
        );
    const client = new PenpotApiClient(apiUri, exporterUri);

    await assert.rejects(
        () => client.captureUrl("abc", { url: "file:///etc/passwd" }),
        (error: unknown) => {
            assert.ok(error instanceof PenpotApiError);
            assert.equal(error.type, "validation");
            assert.equal(error.code, "invalid-url");
            assert.equal(error.hint, "url must be an absolute http or https url");
            assert.ok(error.message.includes("url must be an absolute http or https url"));
            assert.ok(String(error).includes("url must be an absolute http or https url"));
            return true;
        }
    );
});

test("fetchAsset sends Authorization Token header and returns bytes", async () => {
    const payload = Buffer.from([1, 2, 3]);
    respond = (res) => {
        res.writeHead(200, { "content-type": "image/png" });
        res.end(payload);
    };
    const client = new PenpotApiClient(apiUri, exporterUri);

    const bytes = await client.fetchAsset("abc", "/assets/by-id/asset-1");

    assert.equal(lastRequest.method, "GET");
    assert.equal(lastRequest.url, "/assets/by-id/asset-1");
    assert.equal(lastRequest.headers.authorization, "Token abc");
    assert.deepEqual(Array.from(bytes), [1, 2, 3]);
});

test("uploadMedia sends multipart POST with fields and Authorization Token", async () => {
    respond = (res) =>
        transitResponse(
            res,
            200,
            '{"~:id":"~u11111111-1111-1111-1111-111111111111","~:name":"pic.png","~:width":10,' +
                '"~:height":20,"~:mtype":"image/png"}'
        );
    const client = new PenpotApiClient(apiUri, exporterUri);
    const fileId = "22222222-2222-2222-2222-222222222222";

    const result = await client.uploadMedia("abc", fileId, {
        name: "pic.png",
        mimeType: "image/png",
        bytes: new Uint8Array([1, 2, 3]),
    });

    assert.equal(lastRequest.method, "POST");
    assert.equal(lastRequest.url, "/api/main/methods/upload-file-media-object");
    assert.equal(lastRequest.headers.authorization, "Token abc");
    assert.ok(
        (lastRequest.headers["content-type"] ?? "").startsWith("multipart/form-data; boundary="),
        String(lastRequest.headers["content-type"])
    );
    assert.ok(lastRequest.body.includes('name="file-id"'), lastRequest.body);
    assert.ok(lastRequest.body.includes(fileId), lastRequest.body);
    assert.ok(lastRequest.body.includes('name="is-local"'), lastRequest.body);
    assert.ok(lastRequest.body.includes("\r\n\r\ntrue\r\n"), lastRequest.body);
    assert.ok(lastRequest.body.includes('name="name"'), lastRequest.body);
    assert.ok(lastRequest.body.includes("pic.png"), lastRequest.body);
    assert.ok(lastRequest.body.includes('name="content"'), lastRequest.body);
    assert.ok(lastRequest.body.includes('filename="pic.png"'), lastRequest.body);
    assert.ok(lastRequest.body.includes("Content-Type: image/png"), lastRequest.body);
    assert.deepEqual(result, {
        id: "11111111-1111-1111-1111-111111111111",
        name: "pic.png",
        width: 10,
        height: 20,
        mtype: "image/png",
    });
});

test("uploadMedia maps backend errors to PenpotApiError", async () => {
    respond = (res) =>
        transitResponse(res, 400, '{"~:type":"~:validation","~:code":"~:media-type-not-allowed","~:hint":"bad"}');
    const client = new PenpotApiClient(apiUri, exporterUri);

    await assert.rejects(
        () =>
            client.uploadMedia("abc", "22222222-2222-2222-2222-222222222222", {
                name: "bad.txt",
                mimeType: "text/plain",
                bytes: new Uint8Array([1]),
            }),
        (error: unknown) => {
            assert.ok(error instanceof PenpotApiError);
            assert.equal(error.code, "media-type-not-allowed");
            assert.equal(error.hint, "bad");
            return true;
        }
    );
});

test("missing user token raises clear error", async () => {
    respond = (res) => transitResponse(res, 200, "{}");
    const client = new PenpotApiClient(apiUri, exporterUri);

    await assert.rejects(() => client.call("", "get-profile", {}), {
        message:
            "No Penpot user token in this request; connect with ?userToken=<MCP token from Settings → Integrations>",
    });
});
