# Server-side Penpot API — Phase 3 (Parity extras) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Close the remaining gaps to Figma-remote parity: server-side code generation (CSS/HTML/SVG), live-UI design capture (`generate_design_from_url`), and the remaining dashboard/team actions the web app exposes.

**Architecture:** Code generation moves browser-free style/markup logic from the frontend `app.util.code-gen.*` namespaces into `common` `.cljc` files; a backend Clojure generator (`app.mcp.codegen`) produces CSS, HTML and SVG strings and exposes them through a new RPC command and MCP tool. Live-UI capture adds an exporter `POST /api/export/capture` endpoint (Playwright screenshot to an uploaded temp resource); the MCP tool chains capture → `uploadMedia` → Phase 2 `:add-image` into one board. The remaining web actions reuse existing RPC commands through new MCP tools; one audit document records every web action and its MCP coverage.

**Tech Stack:** Clojure, ClojureScript (`common`, `exporter`), Playwright, TypeScript/Node MCP server, Transit JSON.

**Spec:** `docs/superpowers/specs/2026-12-29-penpot-mcp-server-side-api-design.md`

**Prerequisites:** Phase 1 (`docs/superpowers/plans/2026-12-29-penpot-mcp-server-side-api.md`) and Phase 2 (`docs/superpowers/plans/2026-12-29-penpot-mcp-server-side-api-phase-2.md`) complete.

## Global Constraints

- Never `git push`, force-push, or touch git remotes (`AGENTS.md`); do not run git commits unless the user asked in the session.
- Never pipe test output to `head`/`tail`/`grep`; redirect to a file first.
- All reads and mutations keep the same permission checks as the web RPC; no shortcut.
- MCP tool arguments are camelCase; `PenpotApiClient` converts keys to kebab-case Transit keywords; tools extend `PenpotApiTool`, call `callPenpot` (or the client), and return `jsonResponse(result)`.
- Backend tests use `PENPOT_FLAGS="enable-backend-asserts" clojure -M:dev:test --focus <ns>`; exporter `pnpm run test`; MCP `pnpm exec tsx --test <file>` from `mcp/packages/server`; format/lint per module.
- Code generation and capture must not execute untrusted input: no `file:`, `javascript:`, `data:` URLs in capture; no raw unescaped text in generated HTML/SVG/CSS.

## Review Focus

- **Generated HTML/SVG escapes text and attribute values** (e.g. `<script>`, `&`, quotes in `:characters`/`:name`) rather than emitting raw markup; test in Task 1.
- **Capture rejects non-http(s) URL schemes** (`file:///etc/passwd`, `javascript:alert(1)`) before touching the browser; test in Task 3.
- **`generate_design_from_url` failure after capture** (upload or design op fails) leaves the file untouched and reports a clear error; test in Task 4.
- **Backend permission errors** from team/member tools surface `type`/`code`/`hint` to the MCP client; test in Task 5.
- **Audit completeness**: every web action listed in the audit doc names either an MCP tool + RPC command or an explicit out-of-scope reason; checked in Task 7.

---

### Task 1: Shared browser-free codegen and backend generator

**Files:**
- Create: `common/src/app/common/code_gen/common.cljc` (move pure helpers from `frontend/src/app/util/code_gen/common.cljs`)
- Create: `common/src/app/common/code_gen/style_css.cljc`, `style_css_formats.cljc`, `style_css_values.cljc` (move browser-free parts from `frontend/src/app/util/code_gen/`)
- Modify: `frontend/src/app/util/code_gen/common.cljs`, `style_css.cljs`, `style_css_formats.cljs`, `style_css_values.cljs` (require/re-export the common ns; keep React/DOM-bound parts in frontend)
- Create: `backend/src/app/mcp/codegen.clj`
- Test: `backend/test/backend_tests/mcp_codegen_test.clj`

**Interfaces:**
- Consumes: `app.common.files.helpers`, `app.common.geom.shapes`, `app.common.types.shape.layout`, `app.common.types.text`, `app.common.types.fills`, `app.common.types.strokes`, `app.common.types.shape.radius`, `app.common.types.shape.shadow`.
- Produces:
  - `app.common.code-gen.common` pure functions: `shape->selector`, `shape->tag` if present, naming helpers.
  - `app.common.code-gen.style-css` pure helpers: fill/stroke/radius/shadow/text/layout property → CSS declaration maps.
  - `(app.mcp.codegen/generate-code objects shapes format opts)` → string, where `format` is `:css`, `:html` or `:svg`; `opts` may include `{:with-prelude? true}` for CSS.
  - Pure writers in `codegen.clj`: `generate-css`, `generate-html`, `generate-svg` (shapes walked recursively from root ids; supported shape types: frame, group, rect, circle, text, path, bool; unknown types render a positioned `div`/`g` with name).

- [ ] **Step 1: Write failing tests** in `backend/test/backend_tests/mcp_codegen_test.clj` (pure unit tests over shape maps, no DB):
  - `css-for-board-with-rect-and-text`: objects map with board `:frame` 200x100 fill `#112233`, child rect 100x50 fill `#FF0000` with radius, child text "Hello & <world>"; `generate-code` `:css` returns a rule for the board with `width: 200px`, `height: 100px`, `background-color: #112233`, rect rule with `#FF0000`, and text rule with `font-size`.
  - `html-escapes-text-and-names`: `:html` contains `Hello &amp; &lt;world&gt;` (never raw `<world>`), nested elements in parent/child order, and no `<script` emitted when a shape name/text contains `<script>alert(1)</script>`.
  - `svg-contains-escaped-text-and-shapes`: `:svg` starts with `<svg`, contains `<rect` with width/height/x/y attributes, `<text` with escaped characters and escaped `font-family` attribute; shape name with `"` is escaped in attributes.
  - `empty-selection-returns-empty-string`: `generate-code` with empty shape list returns `""` for all formats.
  - `unknown-shape-type-does-not-throw`: a shape with `:type :weird` renders a positioned container without throwing.

- [ ] **Step 2: Run tests to verify failure.**

Run: `cd backend && PENPOT_FLAGS="enable-backend-asserts" clojure -M:dev:test --focus backend-tests.mcp-codegen-test > /tmp/p3-t1.log 2>&1`

- [ ] **Step 3: Implement**

Move the pure helpers from frontend codegen into `common/src/app/common/code_gen/*.cljc` (keep browser-only requires under `#?(:cljs ...)` or leave them in the frontend namespace that re-exports common fns; verify `frontend` tests still pass). Implement `backend/src/app/mcp/codegen.clj`:
  - `html-escape` (`&` `<` `>` `"` `'`) and `css-ident` helpers.
  - CSS: one rule per shape `.<selector> { ...declarations }`; collect selector names per shape unique across the tree.
  - HTML: nested `<div class="...">` for containers/boxes, `<span>`/`<div>` with text content for text shapes; inline `style` only where needed for positioning (absolute x/y/width/height); escape every text/name/attr.
  - SVG: root `<svg viewBox=... width=... height=...>`; `rect`/`ellipse`/`path` (`d` attribute from path content when present, otherwise bounding rect), `text` with `x`/`y`/`font-family`/`font-size`/`fill`; `<g>` for frames/groups with `transform="translate(x,y)"`.
  Keep layout simple and deterministic; tests pin the required properties.

- [ ] **Step 4: Run tests to verify pass; also run `common` JVM tests for moved namespaces and frontend test subset for codegen if present; format/lint for common, backend, frontend.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 2: `mcp-generate-code` RPC command and `generate_code` MCP tool

**Files:**
- Modify: `backend/src/app/rpc/commands/mcp.clj`
- Create: `mcp/packages/server/src/tools/CodegenTools.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts`
- Test: `backend/test/backend_tests/rpc_mcp_read_test.clj`, `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes: Phase 1 `read.clj` file loading/permission helpers and `app.mcp.codegen/generate-code`.
- Produces:
  - RPC `:mcp-generate-code` params `[:map [:file-id ::sm/uuid] [:page-id {:optional true} ::sm/uuid] [:node-id {:optional true} ::sm/uuid] [:format [:enum "css" "html" "svg"]] [:include-children {:optional true} ::sm/boolean]]`; result `{:format string :code string :revn int}`. Requires `:page-id` or `:node-id` (validation error if neither). Permissions via the same read check as `mcp-get-metadata`.
  - MCP tool `generate_code({fileId, pageId?, nodeId?, format, includeChildren?})` → `mcp-generate-code`.

- [ ] **Step 1: Write failing tests**:
  - Backend `generate-code-css-for-page`: seed board + rect + text with `:mcp-apply-design-ops`; call `:mcp-generate-code` with `:page-id` and `:format "css"`; assert `:revn` matches file, `:code` contains board selector/width and text font-size; `:node-id` scoped to the rect returns code for the rect subtree only.
  - Backend `generate-code-requires-anchor`: neither page-id nor node-id → validation error.
  - Backend `generate-code-unknown-format-is-error`.
  - MCP HTTP test: `generate_code` maps to `/api/rpc/command/mcp-generate-code` with kebab params, returns parsed JSON containing `code` and `revn`.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement command in `commands/mcp.clj`** reusing `read/load-file!` + read permission check; resolve page/node objects like `mcp-get-design-context`; call `codegen/generate-code` with the selected root shape ids (node + descendants when `include-children` true, or the shape itself). Add `CodegenTools.ts` (extends `PenpotApiTool`), register.

- [ ] **Step 4: Run backend + MCP tests, typecheck, format/lint.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 3: Exporter URL capture endpoint

**Files:**
- Create: `exporter/src/app/handlers/capture.cljs`
- Modify: `exporter/src/app/router.cljs`
- Modify: `exporter/src/app/handlers.cljs` (wire `capture` route handler)
- Test: `exporter/test/exporter_tests/capture_test.cljs`; register in `exporter/test/exporter_tests/runner.cljs`

**Interfaces:**
- Consumes: `app.browser` (`bw/exec!`, `bw/nav!`, `bw/screenshot`, `bw/wait-for-fonts`), `app.handlers.resources/upload-resource`, `app.auth/resolve-profile-id`/`require-profile-id`.
- Produces:
  - `(capture/conform-params params)` validates `{:url string-with-http-or-https :viewport-width? int(320..4096) :viewport-height? int(320..4096) :full-page? bool :delay-ms? int(0..30000)}`; any other scheme (`file:`, `javascript:`, `data:`, `ftp:`) raises `:type :validation :code :invalid-url`.
  - Route `POST /api/export/capture` (router sees `/capture` after mount prefix) → handler resolves caller via auth token, requires a valid profile, runs capture and returns `{:uri string :width int :height int :mime-type "image/png"}` where `:uri` is the uploaded tempfile URI (same as export resources).

- [ ] **Step 1: Write failing tests** in `capture_test.cljs`:
  - `conform-params accepts http and https urls with defaults` (default viewport 1280x800, full-page false, delay 0).
  - `conform-params rejects file javascript data and ftp schemes`.
  - `conform-params enforces viewport bounds`.
  - `capture-handler returns uploaded uri dimensions and mime type`: redef `bw/exec!` to run the page fn against a fake page returning a tiny PNG byte array, fake `upload-resource` to return `{:uri "http://x/assets/by-id/abc"}`, call handler with a valid auth stub; assert response body map.
  - `capture-handler requires authentication`: `require-profile-id` unknown token → error.

- [ ] **Step 2: Run exporter tests to verify failure.**

- [ ] **Step 3: Implement** `capture.cljs` handler following `export_shapes.cljs`/`handlers.cljs` patterns: validate params with spec; launch through browser pool with viewport size; `bw/nav!` with `wait-until "networkidle"` fallback; optional delay; `wait-for-fonts`; screenshot bytes with `png`; upload tempfile via `upload-resource`; return `:uri :width :height :mime-type`. Router: add `(and (= "post" method) (= "/capture" path))` before legacy fallback. `handlers.cljs`: export a dispatch entry for capture that checks auth and formats response/error like export handlers.

- [ ] **Step 4: Run exporter tests, lint, format.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 4: MCP `generate_design_from_url` tool

**Files:**
- Modify: `mcp/packages/server/src/PenpotApiClient.ts` (add `captureUrl(userToken, params): Promise<{uri, width, height, mimeType}>` posting Transit to `${exporterUri}/api/export/capture`)
- Create: `mcp/packages/server/src/tools/DesignFromUiTool.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts`
- Test: `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes: `PenpotApiClient.captureUrl`, `fetchAsset`, `uploadMedia`, Phase 2 `mcp-apply-design-ops` `:add-image`.
- Produces tool `generate_design_from_url({url, fileId, pageId, name?, x?, y?, width?, height?, viewportWidth?, viewportHeight?, fullPage?})`:
  1. `callPenpot("get-profile")` (reject anonymous id) to get profile id.
  2. `captureUrl` with url/viewport options.
  3. Fetch PNG bytes from returned asset path with `fetchAsset`.
  4. `uploadMedia` bytes as `name.png` `image/png` → media id.
  5. `callPenpot("mcp-apply-design-ops", {fileId, ops: [{op: "add-image", pageId, x: x ?? 0, y: y ?? 0, width: width ?? capture.width, height: height ?? capture.height, mediaId: media.id, name: name ?? "Captured page", ref: "capture"}]})`.
  6. Return JSON `{boardId, mediaId, revn, width, height}`.

- [ ] **Step 1: Write failing tests**:
  - `generate_design_from_url chains capture upload and add-image`: stub exporter `/api/export/capture` returning uri/width/height, stub asset bytes, stub multipart upload returning media id, stub `mcp-apply-design-ops`; assert the sequence of requests, the decoded add-image op has `~:media-id`, dimensions match capture, and tool response JSON has `boardId`/`mediaId`/`revn`.
  - `generate_design_from_url reports capture failure without calling backend`: exporter returns 400 with hint; assert no `mcp-apply-design-ops` request was made and tool text names the exporter.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement `captureUrl`, the tool, register it.** Ensure errors from any chain step bubble with the backend/exporter fields intact.

- [ ] **Step 4: Run MCP tests, typecheck, format.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 5: Team and member tools

**Files:**
- Modify: `mcp/packages/server/src/tools/TeamTools.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts` (register new instances)
- Test: `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes existing RPC commands and schemas: `create-team {name}`, `update-team {id, name}`, `delete-team {id}`, `get-team-users {team-id}`, `update-team-member-role {team-id, member-id, role}`, `delete-team-member {team-id, member-id}`, `create-team-invitations {team-id, emails, role}`, `get-team-invitations {team-id}`, `delete-team-invitation {team-id, email}`.
- Produces tools:
  - `create_team({name})`
  - `update_team({teamId, name})`
  - `delete_team({teamId})`
  - `list_team_members({teamId})`
  - `update_member_role({teamId, memberId, role})` (`role` enum: "owner" | "admin" | "editor"? match `types.team/schema:role` values; check before writing the schema)
  - `remove_member({teamId, memberId})`
  - `invite_members({teamId, emails, role})`
  - `list_invitations({teamId})`
  - `delete_invitation({teamId, email})`

- [ ] **Step 1: Write failing tests** in `BackendTools.http.test.ts`: table cases assert path, Authorization header, kebab-case keys, and response body parse. Add one test where the stub returns a 400 backend error with a hint and assert the tool response text contains the backend `code`/`hint`.
- [ ] **Step 2: Run tests to verify failure.**
- [ ] **Step 3: Implement tools (extend `TeamTools.ts`), register in `PenpotMcpServer.initTools()` if not auto-registered; ensure `emails` is sent as an array (backend schema decodes collection to set).**
- [ ] **Step 4: Run tests, typecheck, format.**
- [ ] **Step 5: Commit only if asked.**

---

### Task 6: File, project and dashboard gap tools

**Files:**
- Modify: `mcp/packages/server/src/tools/FileTools.ts`
- Modify: `mcp/packages/server/src/tools/ProjectTools.ts`
- Test: `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes existing RPC commands/schemas: `set-file-shared {id, is-shared}`, `get-file-summary {id}`, `get-file-stats {id}`, `get-team-recent-files {team-id}`, `get-team-shared-files {team-id}`, `get-team-deleted-files {team-id}`, `restore-deleted-team-files {team-id, ids}`, `permanently-delete-team-files {team-id, ids}`, `update-project-pin {team-id, id, is-pinned}`.
- Produces tools:
  - `set_file_shared({fileId, isShared})`
  - `get_file_summary({fileId})`, `get_file_stats({fileId})`
  - `list_recent_files({teamId})`, `list_shared_files({teamId})`, `list_deleted_files({teamId})`
  - `restore_files({teamId, fileIds})`, `permanently_delete_files({teamId, fileIds})`
  - `pin_project({teamId, projectId, isPinned})`

- [ ] **Step 1: Write failing tests**: table cases per tool with path/header/keys assertions.
- [ ] **Step 2: Run tests to verify failure.**
- [ ] **Step 3: Implement and register.**
- [ ] **Step 4: Run tests, typecheck, format.**
- [ ] **Step 5: Commit only if asked.**

---

### Task 7: Full-catalog test, instructions update and web-action audit document

**Files:**
- Modify: `mcp/packages/server/src/tools/BackendTools.http.test.ts` (tool-list assertion covers the complete Phase 1–3 server-side tool catalog)
- Modify: `mcp/packages/server/data/initial_instructions.md` (add `generate_code`, `generate_design_from_url`, team and file/dashboard tool sections)
- Modify: `mcp/README.md` (list new environment/feature notes if needed)
- Create: `docs/superpowers/specs/2026-12-29-penpot-mcp-web-action-audit.md`

**Interfaces:**
- Consumes: all tools from Phase 1–3.
- Produces: documentation mapping every Penpot web action (dashboard files/projects/teams/invitations, workspace design operations, assets/tokens, sharing/comments, snapshots, media, export, code generation, live capture) to the MCP tool + backend RPC command that serves it, or to an explicit out-of-scope reason (admin console, billing/subscriptions, templates gallery, plugin management — not part of the user-facing web actions in scope).

- [ ] **Step 1:** Add the full tool-name list assertion to the `tools/list` test; run tests.
- [ ] **Step 2:** Write the audit document as a table: web action | MCP tool | backend RPC / exporter endpoint | notes. Include every tool registered in `PenpotMcpServer.initTools()` plus the out-of-scope list.
- [ ] **Step 3:** Update `initial_instructions.md` sections with the new tools and a short workflow for `generate_design_from_url` and `generate_code`.
- [ ] **Step 4:** Verify: MCP tests, `pnpm run build`, `pnpm --filter mcp-server run types:check`, `pnpm run fmt:check`; check the audit table has a row per registered tool (a quick grep/count script run manually and its output pasted into the task report).

- [ ] **Step 5: Commit only if asked.**

---

## Out of scope (recorded in the audit)

- Admin console, subscriptions/billing, Nitrate-internal actions and plugin management screens.
- Text auto-width/auto-height measurement (known spec gap; fixed bounds only).
