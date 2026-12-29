# Server-side Penpot API for the MCP server

Date: 2026-12-29
Status: draft for approval

## Intent

Make the Penpot MCP server work like Figma's hosted remote MCP server: a hosted
endpoint authenticated as the user that reads and changes designs, creates
files and pages, shares files and manages comments, with no Penpot browser tab
open.

Today the MCP server only reaches a file through the MCP plugin running inside
an open workspace tab. Every tool sends a task over WebSocket to that plugin
and the plugin runs against the Plugin API of the one open file. Without a
connected tab no tool works, and the Plugin API cannot create files, manage
projects or create share links.

## Goals

- Every MCP tool works with no Penpot browser session connected and no plugin
  WebSocket.
- MCP tools cover the work the Penpot web app can do: files, projects, teams,
  pages, shapes and their properties, layout, components and library assets,
  tokens, images, share links, comments, versions.
- Tool names and behaviour follow Figma's remote server where an equivalent
  exists (`get_design_context`, `get_metadata`, `get_screenshot`,
  `get_variable_defs`, `get_comments`), with Penpot-named tools for the rest.
- Every mutation runs through the same permission checks, schema validation
  and file validation as the web app's own RPC calls.
- Works with the existing deployment: the nginx `/mcp/stream` proxy, the
  `penpot-mcp` container and the `enable-mcp` flag.

## Non-goals

- An OAuth authorization server. Penpot has no OAuth provider; auth stays the
  existing MCP token shown in Settings > Integrations.
- Replacing or removing the plugin tools (`execute_code`, `export_shape`,
  `import_image`, the developer tools). They stay for live-tab workflows.
- Real-time presence or collaborative sessions.
- Billing, admin console and subscription actions.
- Figma Code Connect or Figma's code-to-canvas (`generate_figma_design`)
  feature; a later phase can add a Penpot equivalent.

## Anti-goals

- A headless browser per user. This is the rejected alternative.
- Design logic in the TypeScript server. The change protocol, geometry,
  layout and validation live in `common` and the backend; a second copy in TS
  would drift.
- Any shortcut around `check-edition-permissions!` or the file schema.

## Constraints and facts checked in the codebase

- Backend RPC is `POST /api/rpc/command/<name>`. It accepts
  `application/transit+json` and `application/json`; Transit is the format the
  frontend sends and avoids keyword/UUID coercion surprises in TS.
- `app.http.access-token/decode-token` verifies the issuer `access-token`. MCP
  tokens are minted with issuer `urn:penpot:mcp-token` (`access-token.clj`), so
  the backend rejects an MCP token on RPC today.
- The token authz middleware (`app.http.access-token/authz`) runs only when
  the `access-tokens` flag is set. The access-token table row stores
  `profile_id`, `perms`, `expires_at` and `type` (`"mcp"`).
- Existing RPC commands already cover: `create-file`, `rename-file`,
  `delete-file`, `duplicate-file`, `get-file`, `get-project-files`,
  `get-team-recent-files`, `get-team-deleted-files`, `create-project`,
  `rename-project`, `delete-project`, `get-projects`, `get-teams`,
  `create-share-link`, `delete-share-link`, `set-file-shared`, comment
  commands, file snapshot commands, media upload commands, `search-files`.
- No high-level design command exists server-side. `update-file` accepts the
  change protocol (`app.common.files.changes`); `common` holds the builders
  (`changes-builder`, `types.shape/setup-shape`, `types.text`,
  `geom.shapes.flex_layout`, `geom.shapes.grid_layout`). `files-update.clj`
  has `get-file`, `persist-file!` public; `update-file-data!`,
  `update-file*` and `process-changes-and-validate` are private.
- Flex/grid layout calculation lives in `common` (`cljc`) and runs on the
  JVM; the frontend currently runs it and sends the resulting position
  changes.
- The exporter service renders screenshots (PNG/SVG/PDF) over HTTP from file
  data, authenticated with the caller token.
- Text measurement for auto-width/auto-height text lives in the frontend WASM
  renderer, not in `common`.
- The MCP server session context already carries the user's MCP token on each
  HTTP request (`PenpotMcpServer.sessionContext`). The TS server has no
  Transit dependency today.

## Approaches considered

1. **Server-side Penpot API (chosen).** The MCP server signs in to Penpot as
   the user and calls backend RPC. Existing commands cover workspace and
   sharing work. New backend commands cover design reads and writes, built on
   `common` change helpers and applied through `update-file`. No browser, low
   memory, scales horizontally, logic stays in the backend.
2. **Server-owned headless app.** The MCP server launches Chromium per user,
   logs in, runs the existing plugin. Full parity on day one, but one browser
   per active user, session lifecycle and a heavier container.
3. **Hybrid.** Backend RPC for management and simple design writes, headless
   only for plugin-only edits. Two code paths to keep consistent.

The chosen approach accepts building design operations feature by feature in
Clojure.

## Architecture

Two layers, both owned by this repository.

### Backend (Clojure)

New RPC namespace `app.rpc.commands.mcp` (registered in `resolve-methods`) with
a design engine under `app.mcp.design` (name may change).

1. **Token auth for MCP.** Accept issuer `urn:penpot:mcp-token` alongside
   `access-token` in access-token decoding, only when the token row has
   `type = mcp`, and only when `enable-mcp` is on. The request resolves to the
   token owner's `profile-id`. Regular access-token behaviour and permission
   checks do not change.
2. **Read commands.**
   - `mcp-get-design-context`: file/page/node subtree with shape type, ids,
     name, bounds, parent, fills, strokes, typography, radius, layout, token
     bindings, component refs. Returns a compact JSON-friendly tree plus the
     file's `revn`, so a read-then-write flow can pass `expected-revn`.
   - `mcp-get-metadata`: sparse outline of a page or file (id, type, name,
     bounds, children), also carrying the file's `revn`.
   - `mcp-get-token-defs`: token sets, themes and tokens of a file.
   - `mcp-get-screenshot`: calls the exporter for a file, page or shape and
     returns PNG (or SVG) bytes.
   - Read scoping: every read takes a required anchor (`pageId` or `nodeId`
     or `fileId` for the outline) and an optional `depth`; when the result
     would exceed a size budget, the response is truncated with an explicit
     `truncated: true` and the ids of children left out, so the caller can
     read them in a follow-up call.
3. **Write command `mcp-apply-design-ops`.** Takes `file-id`, optional
   `expected-revn`, and an ordered list of typed ops. It loads the file, builds
   changes with `common` builders, recalculates flex/grid layout for affected
   containers, then applies and persists the changes through the same
   transaction, locking, validation and notification path as `update-file`.
   One call is one atomic revision bump. Returns created or changed shape ids
   and the new revn.
   - Shared helper: make the `update-file` apply path reusable (a public
     function in `files-update.clj`), instead of copying its transaction code.
   - Cross-references inside a batch: any add op may carry a `ref` label; the
     backend allocates the real UUID and resolves later ops that name that
     `ref` as their parent, frame or target. The response maps each `ref` to
     the created id. A batch can therefore create a board and its children in
     one atomic call.
   - Op groups, added by phase:
     - Pages: add, rename, delete, reorder.
     - Shapes: add board/frame, rectangle, ellipse, text, path, SVG import,
       group; update properties (position, size, name, rotation, opacity,
       visibility, blocked, blend mode, fills, strokes, shadows, blur, corner
       radius, constraints, text properties, grow type); delete; clone;
       reparent; reorder.
     - Layout: add/update flex and grid layout, padding, gaps, sizing, align,
       justify, per-child layout properties, grid cell.
     - Library: create library color, typography, component from shapes,
       instantiate component, detach, delete component; connect libraries.
     - Tokens: create/update token set, theme and tokens; apply token to a
       shape; remove token binding by setting the property.
     - Media: upload is a separate RPC step before the design batch (blob
       storage cannot roll back with the database transaction); the design op
       only attaches an already-uploaded media id as a fill.
4. **Everything else reuses existing RPC commands** through the MCP server:
   files, projects, teams, share links, comments, snapshots, search, recent
   and deleted files.

### MCP server (TypeScript)

1. **Penpot API client.** New `PenpotApiClient` that maps an RPC command name
   and params to the backend HTTP call with `Authorization: Token <userToken>`
   from the session context, Transit request and response, error mapping to
   the tool response. Base URL from a new env var (`PENPOT_API_URI`, defaulting
   to the public URI); added to `docker-compose.yaml` for `penpot-mcp`.
2. **Backend-only tool base class.** Tools that call the Penpot API and never
   touch `PluginBridge`. The tool registry accepts both kinds. Plugin tools
   still require a connected plugin and keep their current error message.
3. **Tool catalog** (initial):
   - Read: `get_design_context`, `get_metadata`, `get_screenshot`,
     `get_variable_defs`, `get_comments`.
   - Workspace: `list_teams`, `list_projects`, `list_files`, `get_file`,
     `create_file`, `rename_file`, `delete_file`, `duplicate_file`,
     `create_project`, `rename_project`, `delete_project`,
     `create_share_link`, `delete_share_link`, `search_files`.
   - Pages and design: `create_page`, `rename_page`, `delete_page`,
     `create_board`, `create_rectangle`, `create_ellipse`, `create_text`,
     `create_path`, `create_shape_from_svg`, `create_group`, `update_shapes`,
     `delete_shapes`, `clone_shape`, `reparent_shape`, `reorder_shape`,
     `set_layout`, `apply_design_ops` for batches, plus library, token and
     media tools as the backend ops land.
   - Comments: `create_comment_thread`, `reply_comment`,
     `resolve_comment_thread`.
4. **Instructions.** `initial_instructions.md` gains a section for the
   server-side tools and states that they work without a connected file; the
   plugin section stays.

## Tool behaviour

- Every tool takes explicit ids (`fileId`, `pageId`, `nodeId`); no implicit
  "current page" state on the server.
- Mutations validate with Zod at the MCP edge and Malli at the backend edge.
- Write tools return created ids and the new revn so a follow-up call can
  build on the result.
- Errors keep the backend's `type`, `code` and `hint`, so an agent can correct
  a bad id, a permission error or a validation error.
- `get_screenshot` returns an MCP image content block; other reads return JSON.

## Phases

1. **Foundation.** Backend MCP-token auth for RPC. TS Penpot API client and
   backend-only tool registration. Workspace tools (teams, projects, files,
   share links, search), comments, read tools, `get_screenshot`. Design ops for
   pages and basic shapes: board, rectangle, ellipse, text (fixed bounds),
   path, update, delete, reparent, reorder.
2. **Design depth.** Flex and grid layout with server-side recalculation,
   grouping, clone, SVG import, library colors, typographies and components,
   tokens, media upload, snapshots and versions.
3. **Parity extras.** Penpot code generation tools (CSS/HTML/SVG), design from
   live UI if wanted, and any web action gaps found by walking the web app.

## Non-functional

- **Permissions:** every read and write calls the same permission helpers as
  the web RPC (`check-edition-permissions!`, `check-read-permissions!`). The
  MCP token acts as its owner with the owner's normal file access, so a
  shared or team file the owner can edit is reachable, and another user's file
  is not. Token scope is every user-facing RPC command the web app calls;
  management routes keep their separate shared-key auth and admin/billing
  RPCs stay outside the MCP tool catalog.
- **Validation:** `update-file`'s schema and referential validation flags run
  unchanged.
- **Concurrency:** each write locks the file row as `update-file` does;
  optional `expected-revn` rejects a stale write.
- **Testing:** backend tests per command against the database (seed file, run
  ops, reload file, assert shapes and geometry, run file validation);
  auth tests proving an MCP token authenticates and a wrong issuer or expired
  token does not; TS unit tests with a mocked client; one end-to-end check
  against the devenv stack with only the MCP token.
- **Observability:** log tool calls and token fingerprints as the server
  already does.
- **Docs:** README configuration table for the new env var, plugin vs
  server-side tool split, and a usage example that creates a file, a page and
  a board.

## Known gaps left to the builder

- Text auto-width/auto-height needs font measurement that currently lives in
  the WASM renderer; v1 creates text with fixed bounds or explicit width and
  height. Measuring via the exporter/WASM can be a later addition.
- Layout recalculation parity with the frontend engine needs a test fixture
  comparing server-computed positions with frontend results.
- `get_screenshot` depends on the exporter service being reachable from the
  MCP container; local mode without exporter should return a clear error.
- Exact list of layout, component and token ops for phase 2 can be ordered by
  what the web app supports and what tests can prove.

## Calls made in this design

- Keep the existing MCP token as the auth mechanism; no OAuth server.
- Use Transit over JSON for the MCP-to-backend client.
- Put all design logic in backend Clojure; the TS server stays a thin protocol
  layer.
- Use one atomic `mcp-apply-design-ops` command behind typed MCP tools.
- Keep the plugin tools; add server-side tools next to them.
- Resolve intra-batch references with caller-supplied `ref` labels.
- Grant the MCP token the owner's normal user-facing RPC scope; management
  routes keep shared-key auth.
- Return the file `revn` from every read tool.
- Upload media in a separate RPC step; design ops only attach media ids.
- Scope every read by anchor and depth, with explicit truncation metadata.
