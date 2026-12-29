import assert from "node:assert/strict";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { afterEach, beforeEach, test } from "node:test";
import transit from "transit-js";
import { type CallToolResult } from "@modelcontextprotocol/client";
import { PenpotMcpServer } from "../PenpotMcpServer";

interface RecordedRequest {
    method?: string;
    url?: string;
    headers: IncomingMessage["headers"];
    body: string;
}

const UUID_A = "11111111-1111-1111-1111-111111111111";
const UUID_B = "22222222-2222-2222-2222-222222222222";
const NODE_ID = "33333333-3333-3333-3333-333333333333";
const PROFILE_ID = "44444444-4444-4444-4444-444444444444";
const ROOT_FRAME_ID = "00000000-0000-0000-0000-000000000000";

let stubServer: Server;
let exporterServer: Server;
let server: PenpotMcpServer;
let baseUrl: string;
let previousEnv: NodeJS.ProcessEnv;
let nextPort = 16_600;
let recordedRequests: RecordedRequest[];
let exporterRequests: RecordedRequest[];
let stubResponses: Record<string, string>;
let stubErrors: Record<string, { status: number; body: string }>;
let stubAssetResponses: Record<string, Buffer>;
let exporterResponseBody: string;
let exporterResponseStatus: number;

beforeEach(async () => {
    previousEnv = { ...process.env };
    recordedRequests = [];
    exporterRequests = [];
    stubResponses = {};
    stubErrors = {};
    stubAssetResponses = {};
    exporterResponseBody = "{}";
    exporterResponseStatus = 200;
    stubServer = createServer((req, res) => {
        let body = "";
        req.setEncoding("utf8");
        req.on("data", (chunk) => (body += chunk));
        req.on("end", () => {
            recordedRequests.push({ method: req.method, url: req.url, headers: req.headers, body });
            const asset = stubAssetResponses[req.url ?? ""];
            if (asset) {
                res.writeHead(200, { "content-type": "application/octet-stream" });
                res.end(asset);
                return;
            }
            const command = req.url?.split("/").pop() ?? "";
            const errorResponse = stubErrors[command];
            if (errorResponse) {
                res.writeHead(errorResponse.status, { "content-type": "application/transit+json" });
                res.end(errorResponse.body);
                return;
            }
            const responseBody = stubResponses[command];
            if (responseBody === "") {
                res.writeHead(204);
                res.end();
            } else {
                const body = responseBody ?? "{}";
                const sse = body.startsWith("event:") || body.startsWith("data:");
                res.writeHead(200, {
                    "content-type": sse ? "text/event-stream;charset=UTF-8" : "application/transit+json",
                });
                res.end(body);
            }
        });
    });
    await new Promise<void>((resolve) => stubServer.listen(0, "127.0.0.1", resolve));
    const { port } = stubServer.address() as AddressInfo;
    exporterServer = createServer((req, res) => {
        let body = "";
        req.setEncoding("utf8");
        req.on("data", (chunk) => (body += chunk));
        req.on("end", () => {
            exporterRequests.push({ method: req.method, url: req.url, headers: req.headers, body });
            res.writeHead(exporterResponseStatus, { "content-type": "application/transit+json" });
            res.end(exporterResponseBody);
        });
    });
    await new Promise<void>((resolve) => exporterServer.listen(0, "127.0.0.1", resolve));
    const { port: exporterPort } = exporterServer.address() as AddressInfo;
    process.env.PENPOT_MCP_SERVER_HOST = "127.0.0.1";
    process.env.PENPOT_MCP_SERVER_PORT = String(nextPort++);
    process.env.PENPOT_MCP_WEBSOCKET_PORT = "0";
    process.env.PENPOT_MCP_DEVENV = "false";
    process.env.PENPOT_MCP_REPL_ENABLE = "false";
    process.env.PENPOT_API_URI = `http://127.0.0.1:${port}`;
    process.env.PENPOT_EXPORTER_URI = `http://127.0.0.1:${exporterPort}`;
    delete process.env.PENPOT_MCP_REDIS_URI;
    server = new PenpotMcpServer(true);
    baseUrl = `http://127.0.0.1:${server.port}`;
    await server.start();
});

afterEach(async () => {
    await server?.stop();
    await new Promise<void>((resolve, reject) => stubServer.close((error) => (error ? reject(error) : resolve())));
    if (exporterServer?.listening) {
        await new Promise<void>((resolve, reject) =>
            exporterServer.close((error) => (error ? reject(error) : resolve()))
        );
    }
    process.env = previousEnv;
});

async function modernRequest(method: string, params: Record<string, unknown> = {}, query = "") {
    return fetch(`${baseUrl}/mcp${query}`, {
        method: "POST",
        headers: {
            "Content-Type": "application/json",
            Accept: "application/json, text/event-stream",
            "MCP-Protocol-Version": "2026-07-28",
            "Mcp-Method": method,
            ...(typeof params.name === "string" ? { "Mcp-Name": params.name } : {}),
        },
        body: JSON.stringify({
            jsonrpc: "2.0",
            id: 1,
            method,
            params: {
                ...params,
                _meta: {
                    "io.modelcontextprotocol/protocolVersion": "2026-07-28",
                    "io.modelcontextprotocol/clientInfo": { name: "penpot-test", version: "1" },
                    "io.modelcontextprotocol/clientCapabilities": {},
                },
            },
        }),
    });
}

async function callToolResult(
    name: string,
    args: Record<string, unknown> = {},
    token = "test-token"
): Promise<CallToolResult> {
    const response = await modernRequest("tools/call", { name, arguments: args }, `?userToken=${token}`);
    const body = (await response.json()) as { result?: CallToolResult };
    assert.equal(response.status, 200, JSON.stringify(body));
    assert.ok(body.result, JSON.stringify(body));
    return body.result;
}

async function callTool(name: string, args: Record<string, unknown> = {}, token = "test-token"): Promise<string> {
    const result = await callToolResult(name, args, token);
    const content = result.content[0];
    assert.ok(content && content.type === "text", JSON.stringify(result));
    return content.text;
}

const SERVER_SIDE_TOOL_NAMES = [
    "list_teams",
    "create_team",
    "update_team",
    "delete_team",
    "list_team_members",
    "update_member_role",
    "remove_member",
    "invite_members",
    "list_invitations",
    "delete_invitation",
    "list_projects",
    "list_files",
    "create_project",
    "rename_project",
    "delete_project",
    "pin_project",
    "get_file",
    "create_file",
    "rename_file",
    "delete_file",
    "duplicate_file",
    "search_files",
    "set_file_shared",
    "get_file_summary",
    "get_file_stats",
    "list_shared_files",
    "list_deleted_files",
    "restore_files",
    "permanently_delete_files",
    "create_share_link",
    "delete_share_link",
    "get_comments",
    "create_comment_thread",
    "reply_comment",
    "resolve_comment_thread",
    "get_metadata",
    "get_design_context",
    "get_variable_defs",
    "generate_code",
    "get_screenshot",
    "generate_design_from_url",
    "upload_image_from_url",
    "upload_image",
    "create_page",
    "rename_page",
    "delete_page",
    "reorder_page",
    "create_board",
    "create_rectangle",
    "create_ellipse",
    "create_text",
    "create_path",
    "update_shapes",
    "delete_shapes",
    "reparent_shape",
    "reorder_shape",
    "set_layout",
    "remove_layout",
    "set_child_layout",
    "set_grid_cell",
    "create_group",
    "ungroup",
    "clone_shape",
    "create_shape_from_svg",
    "create_component",
    "instantiate_component",
    "detach_component",
    "delete_component",
    "add_library_color",
    "add_library_typography",
    "add_token_set",
    "add_token",
    "add_token_theme",
    "apply_token",
    "add_image",
    "set_image_fill",
    "apply_design_ops",
    "list_snapshots",
    "create_snapshot",
    "restore_snapshot",
    "rename_snapshot",
    "delete_snapshot",
    "lock_snapshot",
    "unlock_snapshot",
    "list_file_libraries",
    "get_library_usage",
    "list_library_references",
    "connect_library",
    "disconnect_library",
    "list_team_shared_files",
    "list_recent_files",
];

const PLUGIN_TOOL_NAMES = ["execute_code", "high_level_overview", "penpot_api_info", "export_shape"];

test("lists the complete server-side and plugin tool catalog over HTTP without a plugin connection", async () => {
    const response = await modernRequest("tools/list");
    assert.equal(response.status, 200);
    const body = (await response.json()) as { result: { tools: { name: string }[] } };
    const names = body.result.tools.map((tool) => tool.name);
    for (const name of SERVER_SIDE_TOOL_NAMES) {
        assert.ok(names.includes(name), `missing server-side tool ${name}`);
    }
    for (const name of PLUGIN_TOOL_NAMES) {
        assert.ok(names.includes(name), `missing plugin tool ${name}`);
    }
    assert.deepEqual(
        [...names].sort(),
        [...SERVER_SIDE_TOOL_NAMES, ...PLUGIN_TOOL_NAMES].sort(),
        "registered tools do not match the expected server-side and plugin catalog"
    );
});

test("create_file calls create-file with token and kebab transit keywords", async () => {
    stubResponses["create-file"] = '{"~:id":"~u22222222-2222-2222-2222-222222222222","~:name":"Demo"}';

    const text = await callTool("create_file", { projectId: UUID_A, name: "Demo" });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.method, "POST");
    assert.equal(request.url, "/api/rpc/command/create-file");
    assert.equal(request.headers.authorization, "Token test-token");
    assert.equal(request.headers["content-type"], "application/transit+json");
    assert.ok(request.body.includes("~:project-id"), request.body);
    assert.ok(request.body.includes(UUID_A), request.body);
    assert.ok(request.body.includes("~:name"), request.body);
    assert.ok(!request.body.includes("~:is-shared"), request.body);
    assert.deepEqual(JSON.parse(text), { id: UUID_B, name: "Demo" });
});

test("delete_file returns null for an empty backend response", async () => {
    stubResponses["delete-file"] = "";

    const text = await callTool("delete_file", { fileId: UUID_A });

    assert.equal(recordedRequests[0].url, "/api/rpc/command/delete-file");
    assert.equal(text, "null");
});

test("create_share_link calls create-share-link with pages, permissions and token", async () => {
    stubResponses["create-share-link"] = '{"~:id":"~u22222222-2222-2222-2222-222222222222"}';

    const text = await callTool("create_share_link", {
        fileId: UUID_A,
        pageIds: [UUID_B],
        whoComment: "team",
        whoInspect: "public",
    });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.method, "POST");
    assert.equal(request.url, "/api/rpc/command/create-share-link");
    assert.equal(request.headers.authorization, "Token test-token");
    assert.equal(request.headers["content-type"], "application/transit+json");
    assert.ok(request.body.includes("~:file-id"), request.body);
    assert.ok(request.body.includes(UUID_A), request.body);
    assert.ok(request.body.includes("~:pages"), request.body);
    assert.ok(request.body.includes(UUID_B), request.body);
    assert.ok(request.body.includes("~:who-comment"), request.body);
    assert.ok(request.body.includes("~:who-inspect"), request.body);
    assert.deepEqual(JSON.parse(text), { id: UUID_B });
});

test("create_comment_thread sends file, page, frame, position and content", async () => {
    const frameId = "33333333-3333-3333-3333-333333333333";

    const text = await callTool("create_comment_thread", {
        fileId: UUID_A,
        pageId: UUID_B,
        frameId,
        position: { x: 10, y: 20 },
        content: "Looks good",
    });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.url, "/api/rpc/command/create-comment-thread");
    assert.equal(request.headers.authorization, "Token test-token");
    assert.ok(request.body.includes("~:file-id"), request.body);
    assert.ok(request.body.includes(UUID_A), request.body);
    assert.ok(request.body.includes("~:page-id"), request.body);
    assert.ok(request.body.includes(UUID_B), request.body);
    assert.ok(request.body.includes("~:frame-id"), request.body);
    assert.ok(request.body.includes(frameId), request.body);
    assert.ok(request.body.includes("~:position"), request.body);
    assert.ok(request.body.includes("~:x"), request.body);
    assert.ok(request.body.includes("~:y"), request.body);
    assert.ok(request.body.includes("10"), request.body);
    assert.ok(request.body.includes("20"), request.body);
    assert.ok(request.body.includes("~:content"), request.body);
});

const RPC_CASES: { tool: string; args: Record<string, unknown>; command: string; keys: string[] }[] = [
    { tool: "list_teams", args: {}, command: "get-teams", keys: [] },
    { tool: "list_projects", args: { teamId: UUID_A }, command: "get-projects", keys: ["~:team-id"] },
    { tool: "list_files", args: { projectId: UUID_A }, command: "get-project-files", keys: ["~:project-id"] },
    { tool: "get_file", args: { fileId: UUID_A }, command: "get-file", keys: ["~:id"] },
    {
        tool: "create_project",
        args: { teamId: UUID_A, name: "Team A" },
        command: "create-project",
        keys: ["~:team-id"],
    },
    { tool: "rename_file", args: { fileId: UUID_A, name: "Renamed" }, command: "rename-file", keys: ["~:id"] },
    { tool: "rename_project", args: { projectId: UUID_A, name: "Renamed" }, command: "rename-project", keys: ["~:id"] },
    { tool: "delete_file", args: { fileId: UUID_A }, command: "delete-file", keys: ["~:id"] },
    { tool: "delete_project", args: { projectId: UUID_A }, command: "delete-project", keys: ["~:id"] },
    {
        tool: "duplicate_file",
        args: { fileId: UUID_A, name: "Copy" },
        command: "duplicate-file",
        keys: ["~:file-id", "~:name"],
    },
    {
        tool: "search_files",
        args: { teamId: UUID_A, searchTerm: "demo" },
        command: "search-files",
        keys: ["~:team-id", "~:search-term"],
    },
    {
        tool: "delete_share_link",
        args: { shareLinkId: UUID_A },
        command: "delete-share-link",
        keys: ["~:id"],
    },
    {
        tool: "get_comments",
        args: { fileId: UUID_A },
        command: "get-comment-threads",
        keys: ["~:file-id"],
    },
    {
        tool: "reply_comment",
        args: { threadId: UUID_A, content: "Thanks" },
        command: "create-comment",
        keys: ["~:thread-id", "~:content"],
    },
    {
        tool: "resolve_comment_thread",
        args: { threadId: UUID_A, isResolved: true },
        command: "update-comment-thread",
        keys: ["~:id", "~:is-resolved"],
    },
];

for (const rpcCase of RPC_CASES) {
    test(`${rpcCase.tool} calls ${rpcCase.command}`, async () => {
        const text = await callTool(rpcCase.tool, rpcCase.args);

        assert.equal(recordedRequests.length, 1, text);
        const request = recordedRequests[0];
        assert.equal(request.url, `/api/rpc/command/${rpcCase.command}`);
        assert.equal(request.headers.authorization, "Token test-token");
        for (const key of rpcCase.keys) {
            assert.ok(request.body.includes(key), request.body);
        }
    });
}

const SNAPSHOT_LIBRARY_RPC_CASES: {
    tool: string;
    args: Record<string, unknown>;
    command: string;
    keys: string[];
    values: string[];
    response: string;
    expected: unknown;
}[] = [
    {
        tool: "list_snapshots",
        args: { fileId: UUID_A },
        command: "get-file-snapshots",
        keys: ["~:file-id"],
        values: [UUID_A],
        response: `[{"~:id":"~u${UUID_B}","~:label":"v1"}]`,
        expected: [{ id: UUID_B, label: "v1" }],
    },
    {
        tool: "create_snapshot",
        args: { fileId: UUID_A, label: "before refactor" },
        command: "create-file-snapshot",
        keys: ["~:file-id", "~:label"],
        values: [UUID_A, "before refactor"],
        response: `{"~:id":"~u${UUID_B}","~:label":"before refactor"}`,
        expected: { id: UUID_B, label: "before refactor" },
    },
    {
        tool: "restore_snapshot",
        args: { fileId: UUID_A, snapshotId: UUID_B },
        command: "restore-file-snapshot",
        keys: ["~:file-id", "~:id"],
        values: [UUID_A, UUID_B],
        response: `{"~:id":"~u${UUID_B}"}`,
        expected: { id: UUID_B },
    },
    {
        tool: "rename_snapshot",
        args: { snapshotId: UUID_A, label: "renamed" },
        command: "update-file-snapshot",
        keys: ["~:id", "~:label"],
        values: [UUID_A, "renamed"],
        response: `{"~:id":"~u${UUID_A}","~:label":"renamed"}`,
        expected: { id: UUID_A, label: "renamed" },
    },
    {
        tool: "delete_snapshot",
        args: { snapshotId: UUID_A },
        command: "delete-file-snapshot",
        keys: ["~:id"],
        values: [UUID_A],
        response: `{"~:id":"~u${UUID_A}"}`,
        expected: { id: UUID_A },
    },
    {
        tool: "lock_snapshot",
        args: { snapshotId: UUID_A },
        command: "lock-file-snapshot",
        keys: ["~:id"],
        values: [UUID_A],
        response: `{"~:id":"~u${UUID_A}","~:locked-at":"2026-01-01"}`,
        expected: { id: UUID_A, "locked-at": "2026-01-01" },
    },
    {
        tool: "unlock_snapshot",
        args: { snapshotId: UUID_A },
        command: "unlock-file-snapshot",
        keys: ["~:id"],
        values: [UUID_A],
        response: `{"~:id":"~u${UUID_A}"}`,
        expected: { id: UUID_A },
    },
    {
        tool: "list_file_libraries",
        args: { fileId: UUID_A },
        command: "get-file-libraries",
        keys: ["~:file-id"],
        values: [UUID_A],
        response: `[{"~:id":"~u${UUID_B}","~:name":"Lib"}]`,
        expected: [{ id: UUID_B, name: "Lib" }],
    },
    {
        tool: "get_library_usage",
        args: { fileId: UUID_A },
        command: "get-library-usage",
        keys: ["~:file-id"],
        values: [UUID_A],
        response: `[{"~:id":"~u${UUID_B}"}]`,
        expected: [{ id: UUID_B }],
    },
    {
        tool: "list_library_references",
        args: { fileId: UUID_A },
        command: "get-library-file-references",
        keys: ["~:file-id"],
        values: [UUID_A],
        response: `[{"~:file-id":"~u${UUID_B}"}]`,
        expected: [{ "file-id": UUID_B }],
    },
    {
        tool: "connect_library",
        args: { fileId: UUID_A, libraryId: UUID_B },
        command: "link-file-to-library",
        keys: ["~:file-id", "~:library-id"],
        values: [UUID_A, UUID_B],
        response: `{"~:id":"~u${UUID_B}"}`,
        expected: { id: UUID_B },
    },
    {
        tool: "disconnect_library",
        args: { fileId: UUID_A, libraryId: UUID_B },
        command: "unlink-file-from-library",
        keys: ["~:file-id", "~:library-id"],
        values: [UUID_A, UUID_B],
        response: `{"~:id":"~u${UUID_B}"}`,
        expected: { id: UUID_B },
    },
    {
        tool: "list_team_shared_files",
        args: { teamId: UUID_A },
        command: "get-team-shared-files",
        keys: ["~:team-id"],
        values: [UUID_A],
        response: `[{"~:id":"~u${UUID_B}"}]`,
        expected: [{ id: UUID_B }],
    },
    {
        tool: "list_recent_files",
        args: { teamId: UUID_A },
        command: "get-team-recent-files",
        keys: ["~:team-id"],
        values: [UUID_A],
        response: `[{"~:id":"~u${UUID_B}"}]`,
        expected: [{ id: UUID_B }],
    },
];

for (const rpcCase of SNAPSHOT_LIBRARY_RPC_CASES) {
    test(`${rpcCase.tool} calls ${rpcCase.command} and returns parsed result`, async () => {
        stubResponses[rpcCase.command] = rpcCase.response;

        const text = await callTool(rpcCase.tool, rpcCase.args);

        assert.equal(recordedRequests.length, 1, text);
        const request = recordedRequests[0];
        assert.equal(request.method, "POST");
        assert.equal(request.url, `/api/rpc/command/${rpcCase.command}`);
        assert.equal(request.headers.authorization, "Token test-token");
        assert.equal(request.headers["content-type"], "application/transit+json");
        for (const key of rpcCase.keys) {
            assert.ok(request.body.includes(key), request.body);
        }
        for (const value of rpcCase.values) {
            assert.ok(request.body.includes(value), request.body);
        }
        assert.deepEqual(JSON.parse(text), rpcCase.expected);
    });
}

test("restore_snapshot sends snapshotId as id", async () => {
    const text = await callTool("restore_snapshot", { fileId: UUID_A, snapshotId: UUID_B });

    assert.equal(recordedRequests.length, 1, text);
    const body = decodeTransit(recordedRequests[0].body) as Record<string, unknown>;
    assert.equal(body["file-id"], UUID_A);
    assert.equal(body.id, UUID_B);
    assert.equal(body.snapshotId, undefined);
});

test("get_metadata forwards read options as kebab transit keywords and returns parsed result", async () => {
    stubResponses["mcp-get-metadata"] = '{"~:revn":7,"~:truncated":true,"~:nodes":[]}';

    const text = await callTool("get_metadata", {
        fileId: UUID_A,
        pageId: UUID_B,
        nodeId: "node-1",
        depth: 2,
        maxNodes: 50,
    });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.url, "/api/rpc/command/mcp-get-metadata");
    assert.equal(request.headers.authorization, "Token test-token");
    assert.ok(request.body.includes("~:file-id"), request.body);
    assert.ok(request.body.includes(UUID_A), request.body);
    assert.ok(request.body.includes("~:page-id"), request.body);
    assert.ok(request.body.includes(UUID_B), request.body);
    assert.ok(request.body.includes("~:node-id"), request.body);
    assert.ok(request.body.includes("node-1"), request.body);
    assert.ok(request.body.includes("~:depth"), request.body);
    assert.ok(request.body.includes('"~:depth",2'), request.body);
    assert.ok(request.body.includes("~:max-nodes"), request.body);
    assert.ok(request.body.includes('"~:max-nodes",50'), request.body);
    assert.ok(!request.body.includes("maxNodes"), request.body);
    assert.ok(!request.body.includes("~:maxNodes"), request.body);
    assert.deepEqual(JSON.parse(text), { revn: 7, truncated: true, nodes: [] });
});

test("get_design_context calls mcp-get-design-context with read options", async () => {
    stubResponses["mcp-get-design-context"] = '{"~:revn":3,"~:truncated":false,"~:n":1}';

    const text = await callTool("get_design_context", {
        fileId: UUID_A,
        nodeId: "1:2",
        depth: 1,
        maxNodes: 10,
    });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.url, "/api/rpc/command/mcp-get-design-context");
    assert.ok(request.body.includes("~:file-id"), request.body);
    assert.ok(request.body.includes(UUID_A), request.body);
    assert.ok(request.body.includes("~:node-id"), request.body);
    assert.ok(request.body.includes("1:2"), request.body);
    assert.ok(request.body.includes("~:depth"), request.body);
    assert.ok(request.body.includes("~:max-nodes"), request.body);
    assert.ok(!request.body.includes("~:page-id"), request.body);
    assert.deepEqual(JSON.parse(text), { revn: 3, truncated: false, n: 1 });
});

test("get_variable_defs calls mcp-get-token-defs with only file-id", async () => {
    stubResponses["mcp-get-token-defs"] = '{"~:revn":4,"~:truncated":false,"~:tokens":[]}';

    const text = await callTool("get_variable_defs", { fileId: UUID_A });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.url, "/api/rpc/command/mcp-get-token-defs");
    assert.ok(request.body.includes("~:file-id"), request.body);
    assert.ok(request.body.includes(UUID_A), request.body);
    assert.ok(!request.body.includes("~:page-id"), request.body);
    assert.deepEqual(JSON.parse(text), { revn: 4, truncated: false, tokens: [] });
});

test("generate_code calls mcp-generate-code with kebab params and returns code and revn", async () => {
    stubResponses["mcp-generate-code"] = '{"~:format":"css","~:code":".board { width: 200px; }","~:revn":5}';

    const text = await callTool("generate_code", {
        fileId: UUID_A,
        pageId: UUID_B,
        nodeId: NODE_ID,
        format: "css",
        includeChildren: true,
    });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.method, "POST");
    assert.equal(request.url, "/api/rpc/command/mcp-generate-code");
    assert.equal(request.headers.authorization, "Token test-token");
    assert.equal(request.headers["content-type"], "application/transit+json");
    assert.ok(request.body.includes("~:file-id"), request.body);
    assert.ok(request.body.includes(UUID_A), request.body);
    assert.ok(request.body.includes("~:page-id"), request.body);
    assert.ok(request.body.includes(UUID_B), request.body);
    assert.ok(request.body.includes("~:node-id"), request.body);
    assert.ok(request.body.includes(NODE_ID), request.body);
    assert.ok(request.body.includes("~:format"), request.body);
    assert.ok(request.body.includes('"~:format","css"'), request.body);
    assert.ok(request.body.includes('"~:include-children",true'), request.body);
    assert.ok(!request.body.includes("includeChildren"), request.body);
    assert.deepEqual(JSON.parse(text), {
        format: "css",
        code: ".board { width: 200px; }",
        revn: 5,
    });
});

function decodeTransitKey(key: unknown): string {
    if (typeof key === "string") {
        return key;
    }
    if (transit.isKeyword(key) || transit.isSymbol(key) || transit.isUUID(key)) {
        const text = String(key);
        return text.startsWith(":") ? text.slice(1) : text;
    }
    return String(key);
}

function decodeTransitValue(value: unknown): unknown {
    if (value === null || value === undefined || typeof value !== "object") {
        return value;
    }
    if (transit.isKeyword(value) || transit.isSymbol(value) || transit.isUUID(value)) {
        const text = String(value);
        return text.startsWith(":") ? text.slice(1) : text;
    }
    if (transit.isSet(value)) {
        return Array.from(value, (item) => decodeTransitValue(item));
    }
    if (transit.isMap(value)) {
        const result: Record<string, unknown> = {};
        (value as Map<unknown, unknown>).forEach((entry, key) => {
            result[decodeTransitKey(key)] = decodeTransitValue(entry);
        });
        return result;
    }
    if (Array.isArray(value)) {
        return value.map(decodeTransitValue);
    }
    return value;
}

function decodeTransit(text: string): unknown {
    return decodeTransitValue(transit.reader("json").read(text));
}

const DESIGN_WRITE_OP_CASES: {
    tool: string;
    args: Record<string, unknown>;
    op: string;
    fragments: string[];
}[] = [
    {
        tool: "create_page",
        args: { fileId: UUID_A, name: "Second", ref: "p2" },
        op: "add-page",
        fragments: ['"~:name","Second"', '"~:ref","p2"'],
    },
    {
        tool: "rename_page",
        args: { fileId: UUID_A, pageId: UUID_B, name: "Renamed" },
        op: "rename-page",
        fragments: [`"~:page-id","${UUID_B}"`, '"~:name","Renamed"'],
    },
    {
        tool: "delete_page",
        args: { fileId: UUID_A, pageId: UUID_B },
        op: "delete-page",
        fragments: [`"~:page-id","${UUID_B}"`],
    },
    {
        tool: "reorder_page",
        args: { fileId: UUID_A, pageId: UUID_B, index: 1 },
        op: "reorder-page",
        fragments: [`"~:page-id","${UUID_B}"`, '"~:index",1'],
    },
    {
        tool: "create_board",
        args: {
            fileId: UUID_A,
            pageId: UUID_B,
            x: 10,
            y: 20,
            width: 300,
            height: 200,
            name: "Board",
            parentId: UUID_B,
            fills: [{ fillColor: "#FF0000", fillOpacity: 1 }],
            ref: "b1",
        },
        op: "add-board",
        fragments: [
            '"~:x",10',
            '"~:y",20',
            '"~:width",300',
            '"~:height",200',
            '"~:name","Board"',
            `"~:parent-id","${UUID_B}"`,
            '"~:fill-color","#FF0000"',
            '"~:fill-opacity",1',
            '"~:ref","b1"',
        ],
    },
    {
        tool: "create_rectangle",
        args: { fileId: UUID_A, pageId: UUID_B, x: 0, y: 0, width: 40, height: 30, name: "Rect" },
        op: "add-rectangle",
        fragments: ['"~:width",40', '"~:height",30', '"~:name","Rect"'],
    },
    {
        tool: "create_ellipse",
        args: { fileId: UUID_A, pageId: UUID_B, x: 5, y: 5, width: 12, height: 12 },
        op: "add-ellipse",
        fragments: ['"~:x",5', '"~:width",12', '"~:height",12'],
    },
    {
        tool: "create_text",
        args: {
            fileId: UUID_A,
            pageId: UUID_B,
            x: 0,
            y: 0,
            width: 100,
            height: 20,
            text: "Hello",
            fontSize: 16,
            fontFamily: "Laila",
            fontWeight: 700,
        },
        op: "add-text",
        fragments: ['"~:text","Hello"', '"~:font-size",16', '"~:font-family","Laila"', '"~:font-weight",700'],
    },
    {
        tool: "create_path",
        args: {
            fileId: UUID_A,
            pageId: UUID_B,
            x: 0,
            y: 0,
            width: 50,
            height: 50,
            content: [{ command: "move-to", params: { x: 0, y: 0 } }],
        },
        op: "add-path",
        fragments: ['"~:content"', '"~:command","move-to"'],
    },
    {
        tool: "reparent_shape",
        args: { fileId: UUID_A, pageId: UUID_B, shapeId: NODE_ID, parentId: UUID_B, index: 0 },
        op: "reparent-shape",
        fragments: [`"~:shape-id","${NODE_ID}"`, `"~:parent-id","${UUID_B}"`, '"~:index",0'],
    },
    {
        tool: "reorder_shape",
        args: { fileId: UUID_A, pageId: UUID_B, shapeId: NODE_ID, index: 2 },
        op: "reorder-shape",
        fragments: [`"~:shape-id","${NODE_ID}"`, '"~:index",2'],
    },
];

for (const designCase of DESIGN_WRITE_OP_CASES) {
    test(`${designCase.tool} sends a ${designCase.op} op through mcp-apply-design-ops`, async () => {
        stubResponses["mcp-apply-design-ops"] = '{"~:revn":9,"~:results":[]}';

        const text = await callTool(designCase.tool, designCase.args);

        assert.equal(recordedRequests.length, 1, text);
        const request = recordedRequests[0];
        assert.equal(request.method, "POST");
        assert.equal(request.url, "/api/rpc/command/mcp-apply-design-ops");
        assert.equal(request.headers.authorization, "Token test-token");
        assert.ok(request.body.includes("~:file-id"), request.body);
        assert.ok(request.body.includes(UUID_A), request.body);
        assert.ok(request.body.includes("~:ops"), request.body);
        assert.ok(request.body.includes(`"~:op","${designCase.op}"`), request.body);
        for (const fragment of designCase.fragments) {
            assert.ok(request.body.includes(fragment), request.body);
        }
        assert.deepEqual(JSON.parse(text), { revn: 9, results: [] });
    });
}

const PHASE2_DESIGN_WRITE_OP_CASES: {
    tool: string;
    args: Record<string, unknown>;
    expectedOp: Record<string, unknown>;
}[] = [
    {
        tool: "set_layout",
        args: {
            fileId: UUID_A,
            shapeId: NODE_ID,
            layout: "flex",
            attrs: {
                dir: "row",
                rowGap: 8,
                columnGap: 12,
                padding: { top: 4, left: 8 },
                horizontalSizing: "fill",
            },
        },
        expectedOp: {
            op: "set-layout",
            "shape-id": NODE_ID,
            layout: "flex",
            attrs: {
                dir: "row",
                "row-gap": 8,
                "column-gap": 12,
                padding: { top: 4, left: 8 },
                "horizontal-sizing": "fill",
            },
        },
    },
    {
        tool: "remove_layout",
        args: { fileId: UUID_A, pageId: UUID_B, shapeId: NODE_ID },
        expectedOp: { op: "remove-layout", "page-id": UUID_B, "shape-id": NODE_ID },
    },
    {
        tool: "set_child_layout",
        args: {
            fileId: UUID_A,
            shapeId: NODE_ID,
            attrs: {
                absolute: false,
                horizontalSizing: "fill",
                minWidth: 20,
                margin: { topMargin: 8, bottomMargin: 4 },
            },
        },
        expectedOp: {
            op: "set-child-layout",
            "shape-id": NODE_ID,
            attrs: {
                absolute: false,
                "horizontal-sizing": "fill",
                "min-width": 20,
                margin: { "top-margin": 8, "bottom-margin": 4 },
            },
        },
    },
    {
        tool: "set_grid_cell",
        args: { fileId: UUID_A, shapeId: NODE_ID, row: 2, column: 3, rowSpan: 2, columnSpan: 1 },
        expectedOp: {
            op: "set-grid-cell",
            "shape-id": NODE_ID,
            row: 2,
            column: 3,
            "row-span": 2,
            "column-span": 1,
        },
    },
    {
        tool: "create_group",
        args: { fileId: UUID_A, pageId: UUID_B, shapeIds: [NODE_ID, UUID_B], name: "Group 1", ref: "g1" },
        expectedOp: {
            op: "group",
            "page-id": UUID_B,
            "shape-ids": [NODE_ID, UUID_B],
            name: "Group 1",
            ref: "g1",
        },
    },
    {
        tool: "ungroup",
        args: { fileId: UUID_A, pageId: UUID_B, shapeId: NODE_ID },
        expectedOp: { op: "ungroup", "page-id": UUID_B, "shape-id": NODE_ID },
    },
    {
        tool: "clone_shape",
        args: { fileId: UUID_A, shapeId: NODE_ID, deltaX: 10, deltaY: -5, ref: "c1" },
        expectedOp: {
            op: "clone-shape",
            "shape-id": NODE_ID,
            "delta-x": 10,
            "delta-y": -5,
            ref: "c1",
        },
    },
    {
        tool: "create_shape_from_svg",
        args: {
            fileId: UUID_A,
            pageId: UUID_B,
            svg: "<svg></svg>",
            x: 1,
            y: 2,
            name: "Icon",
            parentId: UUID_B,
            ref: "svg1",
        },
        expectedOp: {
            op: "add-svg",
            "page-id": UUID_B,
            svg: "<svg></svg>",
            x: 1,
            y: 2,
            name: "Icon",
            "parent-id": UUID_B,
            ref: "svg1",
        },
    },
    {
        tool: "create_component",
        args: { fileId: UUID_A, pageId: UUID_B, shapeIds: [NODE_ID], name: "Button", ref: "comp" },
        expectedOp: {
            op: "create-component",
            "page-id": UUID_B,
            "shape-ids": [NODE_ID],
            name: "Button",
            ref: "comp",
        },
    },
    {
        tool: "instantiate_component",
        args: {
            fileId: UUID_A,
            pageId: UUID_B,
            componentId: NODE_ID,
            x: 10,
            y: 20,
            parentId: UUID_A,
            ref: "inst",
        },
        expectedOp: {
            op: "instantiate-component",
            "page-id": UUID_B,
            "component-id": NODE_ID,
            x: 10,
            y: 20,
            "parent-id": UUID_A,
            ref: "inst",
        },
    },
    {
        tool: "detach_component",
        args: { fileId: UUID_A, pageId: UUID_B, shapeId: NODE_ID },
        expectedOp: { op: "detach-component", "page-id": UUID_B, "shape-id": NODE_ID },
    },
    {
        tool: "delete_component",
        args: { fileId: UUID_A, componentId: NODE_ID },
        expectedOp: { op: "delete-component", "component-id": NODE_ID },
    },
    {
        tool: "add_library_color",
        args: { fileId: UUID_A, name: "Brand", color: "#0066FF", opacity: 0.8, ref: "col" },
        expectedOp: {
            op: "add-library-color",
            name: "Brand",
            color: "#0066FF",
            opacity: 0.8,
            ref: "col",
        },
    },
    {
        tool: "add_library_typography",
        args: {
            fileId: UUID_A,
            name: "Heading",
            attrs: { fontFamily: "Roboto", fontSize: "24", fontWeight: "700" },
            ref: "typo",
        },
        expectedOp: {
            op: "add-library-typography",
            name: "Heading",
            attrs: { "font-family": "Roboto", "font-size": "24", "font-weight": "700" },
            ref: "typo",
        },
    },
    {
        tool: "add_token_set",
        args: { fileId: UUID_A, name: "Core", ref: "set" },
        expectedOp: { op: "add-token-set", name: "Core", ref: "set" },
    },
    {
        tool: "add_token",
        args: {
            fileId: UUID_A,
            setId: UUID_B,
            name: "color.primary",
            type: "color",
            value: "#0066FF",
            description: "Brand",
            ref: "tok",
        },
        expectedOp: {
            op: "add-token",
            "set-id": UUID_B,
            name: "color.primary",
            type: "color",
            value: "#0066FF",
            description: "Brand",
            ref: "tok",
        },
    },
    {
        tool: "add_token_theme",
        args: { fileId: UUID_A, group: "brand", name: "Dark", sets: ["Core"], ref: "theme" },
        expectedOp: {
            op: "add-token-theme",
            group: "brand",
            name: "Dark",
            sets: ["Core"],
            ref: "theme",
        },
    },
    {
        tool: "apply_token",
        args: {
            fileId: UUID_A,
            shapeId: NODE_ID,
            tokenName: "color.primary",
            properties: ["fill"],
        },
        expectedOp: {
            op: "apply-token",
            "shape-id": NODE_ID,
            "token-name": "color.primary",
            properties: ["fill"],
        },
    },
    {
        tool: "add_image",
        args: {
            fileId: UUID_A,
            pageId: UUID_B,
            mediaId: NODE_ID,
            x: 1,
            y: 2,
            width: 30,
            height: 40,
            name: "Photo",
            parentId: UUID_B,
            keepAspectRatio: false,
            ref: "img",
        },
        expectedOp: {
            op: "add-image",
            "page-id": UUID_B,
            "media-id": NODE_ID,
            x: 1,
            y: 2,
            width: 30,
            height: 40,
            name: "Photo",
            "parent-id": UUID_B,
            "keep-aspect-ratio": false,
            ref: "img",
        },
    },
    {
        tool: "set_image_fill",
        args: { fileId: UUID_A, shapeId: NODE_ID, mediaId: UUID_B, keepAspectRatio: true },
        expectedOp: {
            op: "set-image-fill",
            "shape-id": NODE_ID,
            "media-id": UUID_B,
            "keep-aspect-ratio": true,
        },
    },
];

for (const designCase of PHASE2_DESIGN_WRITE_OP_CASES) {
    test(`${designCase.tool} sends a Phase 2 op through mcp-apply-design-ops`, async () => {
        stubResponses["mcp-apply-design-ops"] = '{"~:revn":21,"~:results":[]}';

        const text = await callTool(designCase.tool, designCase.args);

        assert.equal(recordedRequests.length, 1, text);
        const request = recordedRequests[0];
        assert.equal(request.method, "POST");
        assert.equal(request.url, "/api/rpc/command/mcp-apply-design-ops");
        assert.equal(request.headers.authorization, "Token test-token");
        const body = decodeTransit(request.body) as { "file-id": string; ops: Record<string, unknown>[] };
        assert.equal(body["file-id"], UUID_A);
        assert.deepEqual(body.ops, [designCase.expectedOp], JSON.stringify(body.ops));
        assert.deepEqual(JSON.parse(text), { revn: 21, results: [] });
    });
}

test("apply_token preserves camelCase property strings for the backend to normalize", async () => {
    stubResponses["mcp-apply-design-ops"] = '{"~:revn":21,"~:results":[]}';

    const text = await callTool("apply_token", {
        fileId: UUID_A,
        shapeId: NODE_ID,
        tokenName: "color.primary",
        properties: ["strokeColor"],
    });

    assert.equal(recordedRequests.length, 1, text);
    const body = decodeTransit(recordedRequests[0].body) as {
        ops: Record<string, unknown>[];
    };
    assert.deepEqual(body.ops, [
        {
            op: "apply-token",
            "shape-id": NODE_ID,
            "token-name": "color.primary",
            properties: ["strokeColor"],
        },
    ]);
});

const PHASE2_OP_NAMES = [
    "add-svg",
    "add-image",
    "set-image-fill",
    "group",
    "ungroup",
    "clone-shape",
    "set-layout",
    "remove-layout",
    "set-child-layout",
    "set-grid-cell",
    "create-component",
    "instantiate-component",
    "detach-component",
    "delete-component",
    "add-library-color",
    "update-library-color",
    "delete-library-color",
    "add-library-typography",
    "update-library-typography",
    "delete-library-typography",
    "add-token-set",
    "add-token",
    "add-token-theme",
    "set-token-set-active",
    "apply-token",
];

test("apply_design_ops accepts every Phase 2 op name", async () => {
    stubResponses["mcp-apply-design-ops"] = '{"~:revn":22,"~:results":[]}';

    const ops = PHASE2_OP_NAMES.map((op) => ({ op }));
    const text = await callTool("apply_design_ops", { fileId: UUID_A, ops });

    assert.equal(recordedRequests.length, 1, text);
    const body = decodeTransit(recordedRequests[0].body) as { ops: { op: string }[] };
    assert.deepEqual(
        body.ops.map((entry) => entry.op),
        PHASE2_OP_NAMES
    );
});

test("create_page returns revn and omits expected-revn when not supplied", async () => {
    stubResponses["mcp-apply-design-ops"] =
        '{"~:revn":12,"~:results":[{"~:index":0,"~:op":"add-page","~:ref":"p2","~:id":"~u22222222-2222-2222-2222-222222222222"}]}';

    const text = await callTool("create_page", { fileId: UUID_A, name: "Second", ref: "p2" });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.url, "/api/rpc/command/mcp-apply-design-ops");
    assert.ok(request.body.includes("~:ops"), request.body);
    assert.ok(request.body.includes('"~:op","add-page"'), request.body);
    assert.ok(request.body.includes("~:file-id"), request.body);
    assert.ok(!request.body.includes("~:expected-revn"), request.body);
    const result = JSON.parse(text) as { revn: number; results: unknown[] };
    assert.equal(result.revn, 12);
});

test("create_board forwards expectedRevn as expected-revn", async () => {
    stubResponses["mcp-apply-design-ops"] = '{"~:revn":5,"~:results":[]}';

    await callTool("create_board", {
        fileId: UUID_A,
        pageId: UUID_B,
        x: 0,
        y: 0,
        width: 100,
        height: 100,
        expectedRevn: 4,
    });

    assert.equal(recordedRequests.length, 1);
    assert.ok(recordedRequests[0].body.includes('"~:expected-revn",4'), recordedRequests[0].body);
});

test("update_shapes batches update-shape ops with kebab-case attrs without requiring page ids", async () => {
    stubResponses["mcp-apply-design-ops"] =
        '{"~:revn":11,"~:results":[{"~:index":0,"~:op":"update-shape"},{"~:index":1,"~:op":"update-shape"}]}';

    const text = await callTool("update_shapes", {
        fileId: UUID_A,
        ops: [
            { shapeId: NODE_ID, attrs: { opacity: 0.5, borderRadius: 4 } },
            { shapeId: UUID_B, pageId: UUID_A, attrs: { characters: "New" } },
        ],
    });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.url, "/api/rpc/command/mcp-apply-design-ops");
    const body = decodeTransit(request.body) as {
        ops: Record<string, unknown>[];
        "expected-revn"?: number;
    };
    assert.equal(body.ops.length, 2, request.body);
    assert.deepEqual(body.ops[0], {
        op: "update-shape",
        "shape-id": NODE_ID,
        attrs: { opacity: 0.5, "border-radius": 4 },
    });
    assert.deepEqual(body.ops[1], {
        op: "update-shape",
        "page-id": UUID_A,
        "shape-id": UUID_B,
        attrs: { characters: "New" },
    });
    assert.equal(body["expected-revn"], undefined);
    assert.deepEqual(JSON.parse(text), {
        revn: 11,
        results: [
            { index: 0, op: "update-shape" },
            { index: 1, op: "update-shape" },
        ],
    });
});

test("update_shapes applies the top-level pageId to ops without their own", async () => {
    stubResponses["mcp-apply-design-ops"] = '{"~:revn":11,"~:results":[{"~:index":0,"~:op":"update-shape"}]}';

    await callTool("update_shapes", {
        fileId: UUID_A,
        pageId: UUID_B,
        ops: [{ shapeId: NODE_ID, attrs: { opacity: 0.25 } }],
    });

    const body = decodeTransit(recordedRequests[0].body) as { ops: Record<string, unknown>[] };
    assert.deepEqual(body.ops[0], {
        op: "update-shape",
        "page-id": UUID_B,
        "shape-id": NODE_ID,
        attrs: { opacity: 0.25 },
    });
});

test("delete_shapes batches delete-shape ops for each shape id", async () => {
    stubResponses["mcp-apply-design-ops"] =
        '{"~:revn":13,"~:results":[{"~:index":0,"~:op":"delete-shape"},{"~:index":1,"~:op":"delete-shape"}]}';

    const text = await callTool("delete_shapes", {
        fileId: UUID_A,
        pageId: UUID_B,
        shapeIds: [NODE_ID, UUID_B],
    });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.url, "/api/rpc/command/mcp-apply-design-ops");
    const body = decodeTransit(request.body) as { ops: Record<string, unknown>[] };
    assert.equal(body.ops.length, 2, request.body);
    assert.deepEqual(body.ops[0], { op: "delete-shape", "page-id": UUID_B, "shape-id": NODE_ID });
    assert.deepEqual(body.ops[1], { op: "delete-shape", "page-id": UUID_B, "shape-id": UUID_B });
    assert.equal(JSON.parse(text).revn, 13);
});

test("apply_design_ops forwards a validated batch with expectedRevn", async () => {
    stubResponses["mcp-apply-design-ops"] = '{"~:revn":14,"~:results":[{"~:index":0,"~:op":"add-page"}]}';

    const text = await callTool("apply_design_ops", {
        fileId: UUID_A,
        ops: [
            { op: "add-page", name: "Third" },
            { op: "add-board", pageId: UUID_B, x: 0, y: 0, width: 10, height: 10 },
        ],
        expectedRevn: 13,
    });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.url, "/api/rpc/command/mcp-apply-design-ops");
    const body = decodeTransit(request.body) as { ops: Record<string, unknown>[]; "expected-revn": number };
    assert.equal(body.ops.length, 2, request.body);
    assert.deepEqual(body.ops[0], { op: "add-page", name: "Third" });
    assert.deepEqual(body.ops[1], { op: "add-board", "page-id": UUID_B, x: 0, y: 0, width: 10, height: 10 });
    assert.equal(body["expected-revn"], 13);
    assert.equal(JSON.parse(text).revn, 14);
});

test("apply_design_ops rejects an op outside the allowed set before calling the backend", async () => {
    const text = await callTool("apply_design_ops", {
        fileId: UUID_A,
        ops: [{ op: "add-page", name: "Second" }, { op: "explode-page" }],
    });

    assert.equal(recordedRequests.length, 0, text);
    assert.ok(text.startsWith("Tool execution failed:"), text);
    assert.ok(text.includes("explode-page"), text);
});

test("get_screenshot exports a png through the exporter and returns an image block", async () => {
    stubResponses["get-profile"] = `{"~:id":"~u${PROFILE_ID}"}`;
    exporterResponseBody =
        '{"~:uri":"http://localhost:9001/assets/by-id/abc","~:filename":"shot.png","~:mtype":"image/png"}';
    const pngBytes = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10, 1, 2, 3]);
    stubAssetResponses["/assets/by-id/abc"] = pngBytes;

    const result = await callToolResult("get_screenshot", {
        fileId: UUID_A,
        pageId: UUID_B,
        nodeId: NODE_ID,
    });

    assert.equal(exporterRequests.length, 1);
    const request = exporterRequests[0];
    assert.equal(request.method, "POST");
    assert.equal(request.url, "/api/export");
    assert.equal(request.headers.authorization, "Token test-token");
    assert.ok(request.body.includes('"~:cmd","~:export-shapes"'), request.body);
    assert.ok(request.body.includes('"~:is-wasm",true'), request.body);
    assert.ok(request.body.includes('"~:wait",true'), request.body);
    assert.ok(request.body.includes(`"~:profile-id","${PROFILE_ID}"`), request.body);

    const profileRequest = recordedRequests.find((entry) => entry.url === "/api/rpc/command/get-profile");
    assert.ok(profileRequest, JSON.stringify(recordedRequests));
    const assetRequest = recordedRequests.find((entry) => entry.url === "/assets/by-id/abc");
    assert.ok(assetRequest, JSON.stringify(recordedRequests));
    assert.equal(assetRequest.headers.authorization, "Token test-token");

    assert.equal(result.content.length, 1);
    const content = result.content[0];
    assert.equal(content.type, "image", JSON.stringify(result));
    if (content.type !== "image") {
        return;
    }
    assert.equal(content.mimeType, "image/png");
    assert.equal(content.data, pngBytes.toString("base64"));
});

test("get_screenshot returns decoded svg text for svg format", async () => {
    stubResponses["get-profile"] = `{"~:id":"~u${PROFILE_ID}"}`;
    exporterResponseBody =
        '{"~:uri":"http://localhost:9001/assets/by-id/vector","~:filename":"shot.svg","~:mtype":"image/svg+xml"}';
    stubAssetResponses["/assets/by-id/vector"] = Buffer.from("<svg></svg>", "utf8");

    const text = await callTool("get_screenshot", { fileId: UUID_A, pageId: UUID_B, format: "svg" });

    assert.equal(text, "<svg></svg>");
    assert.ok(exporterRequests[0].body.includes('"~:type","~:svg"'), exporterRequests[0].body);
    assert.ok(exporterRequests[0].body.includes(`"~:object-id","${ROOT_FRAME_ID}"`), exporterRequests[0].body);
});

test("get_screenshot names the exporter when the exporter returns an error with a hint", async () => {
    stubResponses["get-profile"] = `{"~:id":"~u${PROFILE_ID}"}`;
    exporterResponseStatus = 500;
    exporterResponseBody = '{"~:type":"~:server-error","~:code":"~:internal","~:hint":"renderer exploded"}';

    const text = await callTool("get_screenshot", { fileId: UUID_A, pageId: UUID_B });

    assert.ok(text.startsWith("Tool execution failed:"), text);
    assert.ok(text.includes("Penpot exporter request failed"), text);
    assert.ok(text.includes("renderer exploded"), text);
});

test("get_screenshot reports a clear error when the exporter is unreachable", async () => {
    stubResponses["get-profile"] = `{"~:id":"~u${PROFILE_ID}"}`;
    await new Promise<void>((resolve, reject) => exporterServer.close((error) => (error ? reject(error) : resolve())));

    const text = await callTool("get_screenshot", { fileId: UUID_A, pageId: UUID_B });

    assert.ok(text.startsWith("Tool execution failed:"), text);
    assert.ok(text.toLowerCase().includes("exporter"), text);
});

test("get_screenshot rejects the anonymous profile id as unauthenticated", async () => {
    stubResponses["get-profile"] = `{"~:id":"~u${ROOT_FRAME_ID}"}`;

    const text = await callTool("get_screenshot", { fileId: UUID_A, pageId: UUID_B });

    assert.equal(exporterRequests.length, 0, text);
    assert.ok(text.startsWith("Tool execution failed:"), text);
    assert.ok(text.toLowerCase().includes("authenticated"), text);
});

test("upload_image_from_url calls create-file-media-object-from-url with is-local true", async () => {
    stubResponses["create-file-media-object-from-url"] =
        '{"~:id":"~u22222222-2222-2222-2222-222222222222","~:name":"pic.png",' +
        '"~:width":10,"~:height":20,"~:mtype":"image/png"}';

    const text = await callTool("upload_image_from_url", {
        fileId: UUID_A,
        url: "https://example.com/pic.png",
        name: "pic.png",
    });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.method, "POST");
    assert.equal(request.url, "/api/rpc/command/create-file-media-object-from-url");
    assert.equal(request.headers.authorization, "Token test-token");
    assert.ok(request.body.includes("~:file-id"), request.body);
    assert.ok(request.body.includes(UUID_A), request.body);
    assert.ok(request.body.includes("~:is-local"), request.body);
    assert.ok(request.body.includes('"~:is-local",true'), request.body);
    assert.ok(request.body.includes("~:url"), request.body);
    assert.ok(request.body.includes("https://example.com/pic.png"), request.body);
    assert.ok(request.body.includes("~:name"), request.body);
    assert.deepEqual(JSON.parse(text), {
        id: UUID_B,
        name: "pic.png",
        width: 10,
        height: 20,
        mtype: "image/png",
    });
});

test("upload_image posts multipart form data to upload-file-media-object", async () => {
    stubResponses["upload-file-media-object"] =
        '{"~:id":"~u22222222-2222-2222-2222-222222222222","~:name":"pic.png",' +
        '"~:width":10,"~:height":20,"~:mtype":"image/png"}';

    const text = await callTool("upload_image", {
        fileId: UUID_A,
        name: "pic.png",
        mimeType: "image/png",
        dataBase64: Buffer.from([1, 2, 3]).toString("base64"),
    });

    assert.equal(recordedRequests.length, 1, text);
    const request = recordedRequests[0];
    assert.equal(request.method, "POST");
    assert.equal(request.url, "/api/main/methods/upload-file-media-object");
    assert.equal(request.headers.authorization, "Token test-token");
    assert.ok(
        (request.headers["content-type"] ?? "").startsWith("multipart/form-data; boundary="),
        String(request.headers["content-type"])
    );
    assert.ok(request.body.includes('name="file-id"'), request.body);
    assert.ok(request.body.includes(UUID_A), request.body);
    assert.ok(request.body.includes('name="is-local"'), request.body);
    assert.ok(request.body.includes("\r\n\r\ntrue\r\n"), request.body);
    assert.ok(request.body.includes('name="name"'), request.body);
    assert.ok(request.body.includes("pic.png"), request.body);
    assert.ok(request.body.includes('name="content"'), request.body);
    assert.ok(request.body.includes('filename="pic.png"'), request.body);
    assert.ok(request.body.includes("Content-Type: image/png"), request.body);
    assert.deepEqual(JSON.parse(text), {
        id: UUID_B,
        name: "pic.png",
        width: 10,
        height: 20,
        mtype: "image/png",
    });
});

test("generate_design_from_url chains capture upload and add-image", async () => {
    const MEDIA_ID = "55555555-5555-5555-5555-555555555555";
    const pngBytes = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10, 1, 2, 3]);
    stubResponses["get-profile"] = `{"~:id":"~u${PROFILE_ID}"}`;
    exporterResponseBody =
        '{"~:uri":"http://localhost:9001/assets/by-id/capture-1","~:width":1280,' +
        '"~:height":2200,"~:mime-type":"image/png"}';
    stubAssetResponses["/assets/by-id/capture-1"] = pngBytes;
    stubResponses["upload-file-media-object"] =
        `{"~:id":"~u${MEDIA_ID}","~:name":"Captured page.png",` +
        '"~:width":1280,"~:height":2200,"~:mtype":"image/png"}';
    stubResponses["mcp-apply-design-ops"] =
        `{"~:revn":31,"~:results":[{"~:index":0,"~:op":"add-image","~:ref":"capture","~:id":"~u${NODE_ID}"}]}`;

    const text = await callTool("generate_design_from_url", {
        url: "https://example.com/page",
        fileId: UUID_A,
        pageId: UUID_B,
        viewportWidth: 1280,
        viewportHeight: 800,
        fullPage: true,
    });

    assert.equal(exporterRequests.length, 1, JSON.stringify(exporterRequests));
    const exporterRequest = exporterRequests[0];
    assert.equal(exporterRequest.method, "POST");
    assert.equal(exporterRequest.url, "/api/export/capture");
    assert.equal(exporterRequest.headers.authorization, "Token test-token");
    assert.equal(exporterRequest.headers["content-type"], "application/transit+json");
    assert.ok(exporterRequest.body.includes('"~:url","https://example.com/page"'), exporterRequest.body);
    assert.ok(exporterRequest.body.includes('"~:viewport-width",1280'), exporterRequest.body);
    assert.ok(exporterRequest.body.includes('"~:viewport-height",800'), exporterRequest.body);
    assert.ok(exporterRequest.body.includes('"~:full-page?",true'), exporterRequest.body);

    assert.deepEqual(
        recordedRequests.map((entry) => entry.url),
        [
            "/api/rpc/command/get-profile",
            "/assets/by-id/capture-1",
            "/api/main/methods/upload-file-media-object",
            "/api/rpc/command/mcp-apply-design-ops",
        ]
    );
    for (const request of recordedRequests) {
        assert.equal(request.headers.authorization, "Token test-token");
    }

    const uploadRequest = recordedRequests[2];
    assert.ok(
        (uploadRequest.headers["content-type"] ?? "").startsWith("multipart/form-data; boundary="),
        String(uploadRequest.headers["content-type"])
    );
    assert.ok(uploadRequest.body.includes('name="file-id"'), uploadRequest.body);
    assert.ok(uploadRequest.body.includes(UUID_A), uploadRequest.body);
    assert.ok(uploadRequest.body.includes('name="name"'), uploadRequest.body);
    assert.ok(uploadRequest.body.includes("Captured page.png"), uploadRequest.body);
    assert.ok(uploadRequest.body.includes('name="content"'), uploadRequest.body);
    assert.ok(uploadRequest.body.includes("Content-Type: image/png"), uploadRequest.body);

    const applyRequest = recordedRequests[3];
    const applyBody = decodeTransit(applyRequest.body) as { "file-id": string; ops: Record<string, unknown>[] };
    assert.equal(applyBody["file-id"], UUID_A);
    assert.deepEqual(applyBody.ops, [
        {
            op: "add-image",
            "page-id": UUID_B,
            x: 0,
            y: 0,
            width: 1280,
            height: 2200,
            "media-id": MEDIA_ID,
            name: "Captured page",
            ref: "capture",
        },
    ]);

    assert.deepEqual(JSON.parse(text), {
        boardId: NODE_ID,
        mediaId: MEDIA_ID,
        revn: 31,
        width: 1280,
        height: 2200,
    });
});

test("generate_design_from_url reports capture failure without calling backend", async () => {
    stubResponses["get-profile"] = `{"~:id":"~u${PROFILE_ID}"}`;
    exporterResponseStatus = 400;
    exporterResponseBody =
        '{"~:type":"~:validation","~:code":"~:invalid-url","~:hint":"url must be an absolute http or https url"}';

    const text = await callTool("generate_design_from_url", {
        url: "file:///etc/passwd",
        fileId: UUID_A,
        pageId: UUID_B,
    });

    assert.equal(exporterRequests.length, 1);
    assert.ok(text.startsWith("Tool execution failed:"), text);
    assert.ok(text.includes("Penpot exporter"), text);
    assert.ok(text.includes("url must be an absolute http or https url"), text);
    assert.ok(
        recordedRequests.every((entry) => entry.url === "/api/rpc/command/get-profile"),
        JSON.stringify(recordedRequests)
    );
    assert.equal(
        recordedRequests.some((entry) => entry.url === "/api/rpc/command/mcp-apply-design-ops"),
        false
    );
});

const TEAM_RPC_CASES: {
    tool: string;
    args: Record<string, unknown>;
    command: string;
    body: Record<string, unknown>;
    response: string;
    expected: unknown;
}[] = [
    {
        tool: "create_team",
        args: { name: "Design" },
        command: "create-team",
        body: { name: "Design" },
        response: `{"~:id":"~u${UUID_B}","~:name":"Design"}`,
        expected: { id: UUID_B, name: "Design" },
    },
    {
        tool: "update_team",
        args: { teamId: UUID_A, name: "Renamed Team" },
        command: "update-team",
        body: { id: UUID_A, name: "Renamed Team" },
        response: `{"~:id":"~u${UUID_A}","~:name":"Renamed Team"}`,
        expected: { id: UUID_A, name: "Renamed Team" },
    },
    {
        tool: "delete_team",
        args: { teamId: UUID_A },
        command: "delete-team",
        body: { id: UUID_A },
        response: "",
        expected: null,
    },
    {
        tool: "list_team_members",
        args: { teamId: UUID_A },
        command: "get-team-users",
        body: { "team-id": UUID_A },
        response: `[{"~:id":"~u${UUID_B}","~:role":"~:admin"}]`,
        expected: [{ id: UUID_B, role: "admin" }],
    },
    {
        tool: "update_member_role",
        args: { teamId: UUID_A, memberId: UUID_B, role: "editor" },
        command: "update-team-member-role",
        body: { "team-id": UUID_A, "member-id": UUID_B, role: "editor" },
        response: "",
        expected: null,
    },
    {
        tool: "remove_member",
        args: { teamId: UUID_A, memberId: UUID_B },
        command: "delete-team-member",
        body: { "team-id": UUID_A, "member-id": UUID_B },
        response: "",
        expected: null,
    },
    {
        tool: "invite_members",
        args: { teamId: UUID_A, emails: ["a@example.com", "b@example.com"], role: "editor" },
        command: "create-team-invitations",
        body: {
            "team-id": UUID_A,
            emails: ["a@example.com", "b@example.com"],
            role: "editor",
        },
        response: `[{"~:email":"a@example.com","~:role":"~:editor"}]`,
        expected: [{ email: "a@example.com", role: "editor" }],
    },
    {
        tool: "list_invitations",
        args: { teamId: UUID_A },
        command: "get-team-invitations",
        body: { "team-id": UUID_A },
        response: `[{"~:email":"a@example.com","~:role":"~:editor"}]`,
        expected: [{ email: "a@example.com", role: "editor" }],
    },
    {
        tool: "delete_invitation",
        args: { teamId: UUID_A, email: "a@example.com" },
        command: "delete-team-invitation",
        body: { "team-id": UUID_A, email: "a@example.com" },
        response: "",
        expected: null,
    },
];

for (const rpcCase of TEAM_RPC_CASES) {
    test(`${rpcCase.tool} calls ${rpcCase.command} with kebab transit params and parses result`, async () => {
        stubResponses[rpcCase.command] = rpcCase.response;

        const text = await callTool(rpcCase.tool, rpcCase.args);

        assert.equal(recordedRequests.length, 1, text);
        const request = recordedRequests[0];
        assert.equal(request.method, "POST");
        assert.equal(request.url, `/api/rpc/command/${rpcCase.command}`);
        assert.equal(request.headers.authorization, "Token test-token");
        assert.equal(request.headers["content-type"], "application/transit+json");
        assert.deepEqual(decodeTransit(request.body), rpcCase.body);
        assert.deepEqual(JSON.parse(text), rpcCase.expected);
    });
}

const FILE_PROJECT_RPC_CASES: {
    tool: string;
    args: Record<string, unknown>;
    command: string;
    body: Record<string, unknown>;
    response: string;
    expected: unknown;
}[] = [
    {
        tool: "set_file_shared",
        args: { fileId: UUID_A, isShared: true },
        command: "set-file-shared",
        body: { id: UUID_A, "is-shared": true },
        response: `{"~:id":"~u${UUID_A}","~:name":"Demo","~:is-shared":true}`,
        expected: { id: UUID_A, name: "Demo", "is-shared": true },
    },
    {
        tool: "get_file_summary",
        args: { fileId: UUID_A },
        command: "get-file-summary",
        body: { id: UUID_A },
        response: `{"~:name":"Demo","~:colors":[]}`,
        expected: { name: "Demo", colors: [] },
    },
    {
        tool: "get_file_stats",
        args: { fileId: UUID_A },
        command: "get-file-stats",
        body: { id: UUID_A },
        response: `{"~:file-id":"~u${UUID_A}","~:page-count":2,"~:revn":7}`,
        expected: { "file-id": UUID_A, "page-count": 2, revn: 7 },
    },
    {
        tool: "list_shared_files",
        args: { teamId: UUID_A },
        command: "get-team-shared-files",
        body: { "team-id": UUID_A },
        response: `[{"~:id":"~u${UUID_B}","~:name":"Lib"}]`,
        expected: [{ id: UUID_B, name: "Lib" }],
    },
    {
        tool: "list_deleted_files",
        args: { teamId: UUID_A },
        command: "get-team-deleted-files",
        body: { "team-id": UUID_A },
        response: `[{"~:id":"~u${UUID_B}","~:name":"Gone"}]`,
        expected: [{ id: UUID_B, name: "Gone" }],
    },
    {
        tool: "restore_files",
        args: { teamId: UUID_A, fileIds: [UUID_B] },
        command: "restore-deleted-team-files",
        body: { "team-id": UUID_A, ids: [UUID_B] },
        response: `event: progress\ndata: {"~:file-id":"~u${UUID_B}","~:index":1,"~:total":1}\n\nevent: end\ndata: {"~#set":["~u${UUID_B}"]}\n\n`,
        expected: [UUID_B],
    },
    {
        tool: "permanently_delete_files",
        args: { teamId: UUID_A, fileIds: [UUID_B] },
        command: "permanently-delete-team-files",
        body: { "team-id": UUID_A, ids: [UUID_B] },
        response: `event: progress\ndata: {"~:file-id":"~u${UUID_B}","~:index":1,"~:total":1}\n\nevent: end\ndata: {"~#set":["~u${UUID_B}"]}\n\n`,
        expected: [UUID_B],
    },
    {
        tool: "pin_project",
        args: { teamId: UUID_A, projectId: UUID_B, isPinned: true },
        command: "update-project-pin",
        body: { "team-id": UUID_A, id: UUID_B, "is-pinned": true },
        response: "",
        expected: null,
    },
];

for (const rpcCase of FILE_PROJECT_RPC_CASES) {
    test(`${rpcCase.tool} calls ${rpcCase.command} with kebab transit params and parses result`, async () => {
        stubResponses[rpcCase.command] = rpcCase.response;

        const text = await callTool(rpcCase.tool, rpcCase.args);

        assert.equal(recordedRequests.length, 1, text);
        const request = recordedRequests[0];
        assert.equal(request.method, "POST");
        assert.equal(request.url, `/api/rpc/command/${rpcCase.command}`);
        assert.equal(request.headers.authorization, "Token test-token");
        assert.equal(request.headers["content-type"], "application/transit+json");
        assert.deepEqual(decodeTransit(request.body), rpcCase.body);
        assert.deepEqual(JSON.parse(text), rpcCase.expected);
    });
}

test("create_team keeps backend error code and hint in the tool response", async () => {
    stubErrors["create-team"] = {
        status: 400,
        body: '{"~:type":"~:validation","~:code":"~:invalid-team-name",' + '"~:hint":"Team name cannot contain dots"}',
    };

    const text = await callTool("create_team", { name: "bad.name" });

    assert.ok(text.startsWith("Tool execution failed:"), text);
    assert.ok(text.includes("code=invalid-team-name"), text);
    assert.ok(text.includes("hint=Team name cannot contain dots"), text);
});

test("backend validation errors keep type, code, hint and explain in the tool response", async () => {
    stubErrors["mcp-apply-design-ops"] = {
        status: 400,
        body:
            '{"~:type":"~:validation","~:code":"~:params-validation","~:hint":"Invalid design ops",' +
            '"~:explain":{"~:errors":["missing x"]}}',
    };

    const text = await callTool("create_page", { fileId: UUID_A, name: "Second" });

    assert.ok(text.startsWith("Tool execution failed:"), text);
    assert.ok(text.includes("type=validation"), text);
    assert.ok(text.includes("code=params-validation"), text);
    assert.ok(text.includes("hint=Invalid design ops"), text);
    assert.ok(text.includes("missing x"), text);
});
