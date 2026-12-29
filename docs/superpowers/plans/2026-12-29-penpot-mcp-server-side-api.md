# Server-side Penpot API for the MCP Server — Phase 1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let the hosted Penpot MCP server work without any open browser tab, by authenticating as the user against Penpot's backend RPC and exposing workspace, sharing, comment, design-read and basic design-write tools.

**Architecture:** The MCP server (TypeScript) becomes a thin protocol layer: a `PenpotApiClient` calls backend RPC commands with the user's MCP token. Backend Clojure gains `apply-changes!` (reusable write path) and two new RPC areas under `app.rpc.commands.mcp`: a read API (`mcp-get-metadata`, `mcp-get-design-context`, `mcp-get-token-defs`) and one atomic write command (`mcp-apply-design-ops`) backed by a design engine in `app.mcp.design`. Everything else reuses existing RPC commands. The exporter gains access-token auth so `get_screenshot` works with the same token.

**Tech Stack:** Clojure (backend), ClojureScript (exporter), TypeScript/Node with Zod and MCP SDK (server), Transit JSON, Malli schemas.

**Spec:** `docs/superpowers/specs/2026-12-29-penpot-mcp-server-side-api-design.md`

**Scope:** This plan implements Phase 1 of the spec only. Phase 2 (flex/grid layout, group, clone, SVG import, components, library assets, tokens, media, snapshots) and Phase 3 (code generation, live-UI design) get their own plans after Phase 1 lands. Tools listed in the spec for later phases are not built here.

## Global Constraints

- Never `git push`, force-push, or touch any git remote (`AGENTS.md`).
- Do not run any `git commit` step unless the user explicitly asked for commits in this session; where a commit step exists, perform it only then, and check the message with `./scripts/check-commit` (subject ≤70 chars, body wrapped ≤76 chars).
- Never edit `CHANGES.md` by hand.
- Never pipe test output directly to `head`/`tail`/`grep`; redirect to a file first (`command > /tmp/out.txt 2>&1`), then read the file.
- Read `.serena/memories/critical-info.md`, `backend/core.md`, `backend/testing.md`, `mcp/core.md` and `testing.md` before writing code.
- Backend CLI commands run from `backend/`; MCP CLI commands run from `mcp/`; exporter CLI commands run from `exporter/`.
- Backend tests: preferred `scripts/ci backend --test` from repo root; isolated subset `cd backend && PENPOT_FLAGS="enable-backend-asserts" clojure -M:dev:test --focus <ns>`. Lint `pnpm run lint:clj`, format `pnpm run fmt:clj` (from `backend/`).
- MCP tests: `cd mcp && pnpm test` or `pnpm --filter mcp-server test`; build `pnpm run build`; format `pnpm run fmt`; type check `pnpm --filter mcp-server run types:check`.
- Exporter tests: `cd exporter && pnpm run test`; lint `pnpm run lint:clj`; format `pnpm run fmt:clj`.
- All design mutations go through the same permission checks (`check-edition-permissions!`, `check-read-permissions!`) and validation flags as `update-file`; no shortcut.
- The MCP token acts as its owner on user-facing RPC commands; management routes keep shared-key auth.
- Every design-ops batch is one atomic revision bump; a failed op writes nothing.
- MCP tool argument keys are camelCase in TypeScript; `PenpotApiClient` converts object keys to kebab-case Transit keywords. Op keyword values (`"add-page"`, `"board"`, `"png"`) are accepted as plain strings by new backend schemas and normalized with `keyword`.

## Review Focus

- **Expired, malformed or unknown-issuer MCP token** must never authenticate a request or fall back to anonymous; test in Task 1.
- **Reference to a missing or malformed shape id/`ref` inside a batch** must fail the whole batch with a clear validation error and leave the file untouched; test in Task 3 and Task 4.
- **Cross-user file access** through any MCP-backed RPC must be refused by the backend permission checks; test in Task 2 and Task 3.
- **Stale write** with `expected-revn` must raise `:revn-conflict` and leave the file unchanged; test in Task 2.
- **Large read** must return explicit truncation metadata instead of an unbounded tree; test in Task 6.

---

### Task 1: MCP access token authenticates backend RPC

**Files:**
- Modify: `backend/src/app/http/access_token.clj`
- Test: `backend/test/backend_tests/mcp_token_auth_test.clj`

**Interfaces:**
- Consumes: `app.tokens/verify`, `app.rpc.commands.access-token/create-access-token` (signature `[cfg profile-id name expiration type]`).
- Produces: `app.http.access-token/decode-token [cfg token]` returns claims for issuers `"access-token"` and `"urn:penpot:mcp-token"`, else `nil`; `wrap-authz` injects `::actoken/profile-id`, `::actoken/perms`, `::actoken/type` for MCP-type token rows only when `:mcp` is in `app.config/flags`; `authz` middleware compiles when either `:access-tokens` or `:mcp` flag is set.

- [ ] **Step 1: Write the failing test**

Create `backend/test/backend_tests/mcp_token_auth_test.clj` using the same fixture pattern as `rpc_access_tokens_test.clj` (`th/state-init`, `th/database-reset`). Tests:
  - `decode-token-accepts-mcp-token`: create profile; create an MCP token via `(db/tx-run! th/*system* access-token/create-access-token (:id prof) "mcp" nil "mcp")`; assert `(actoken/decode-token th/*system* (:token atoken))` has `:tid (:id atoken)` and `:iss "urn:penpot:mcp-token"`.
  - `decode-token-accepts-regular-access-token`: same with `type "access-token"` (or `nil`) still decodes.
  - `decode-token-rejects-unknown-issuer`: mint a token with `app.tokens/generate` using `:iss "something-else"`; assert `decode-token` returns `nil`.
  - `decode-token-rejects-expired-mcp-token`: create with `:expiration "-1h"`; assert `decode-token` returns `nil` (or throws and the test asserts the nil result from the `try` catch, whichever matches existing `decode-token` behaviour).
  - `authz-injects-profile-for-mcp-token-when-mcp-flag-on`: `with-redefs [app.config/flags #{:mcp}]`, call `(#'actoken/wrap-authz (fn [req] req) th/*system*)` with `{::http/auth-data {:type :token :token (:token atoken) :claims {:tid (:id atoken)}}}`; assert `::actoken/profile-id` is `(:id prof)`.
  - `authz-skips-mcp-token-when-mcp-flag-off`: same but `app.config/flags #{}`; assert `::actoken/profile-id` is nil.
  - `authz-still-injects-profile-for-regular-access-token`: regular token with `flags #{:access-tokens}` still sets `::actoken/profile-id`.

- [ ] **Step 2: Run test to verify it fails**

Run: `cd backend && PENPOT_FLAGS="enable-backend-asserts" clojure -M:dev:test --focus backend-tests.mcp-token-auth-test > /tmp/mcp-auth.log 2>&1`
Expected: FAIL (decode-token returns nil for MCP token; wrap-authz has no flag gating).

- [ ] **Step 3: Implement the auth change in `backend/src/app/http/access_token.clj`**

Decode without checking `:iss` via `tokens/verify`, accept `(:iss claims)` in `#{"access-token" "urn:penpot:mcp-token"}`, return `nil` for anything else or any exception (keep existing `ex/ignoring`-style behaviour). Change `authz` compile predicate to `(or (contains? cf/flags :access-tokens) (contains? cf/flags :mcp))`. In `wrap-authz`, read `:type` from the token row and skip marking the request authenticated when `(= type "mcp")` and `:mcp` is not in `cf/flags`; regular access tokens behave as before.

- [ ] **Step 4: Run test to verify it passes**

Run: same command > `/tmp/mcp-auth.log 2>&1`; expected PASS. Run existing access-token test namespace too (`--focus backend-tests.rpc-access-tokens-test --focus backend-tests.http-assets-test > /tmp/mcp-auth-reg.log 2>&1`) and confirm PASS.

- [ ] **Step 5: Format and lint**

Run: `cd backend && pnpm run fmt:clj && pnpm run lint:clj > /tmp/mcp-auth-lint.log 2>&1`; expected exit 0.

- [ ] **Step 6: Commit (only if the user asked for commits)**

```bash
git add backend/src/app/http/access_token.clj backend/test/backend_tests/mcp_token_auth_test.clj
git commit -m "feat(backend): accept MCP access tokens on RPC auth"
```

---

### Task 2: Reusable apply-changes write path in files-update

**Files:**
- Modify: `backend/src/app/rpc/commands/files_update.clj`
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj` (created here, extended in Tasks 3–5)

**Interfaces:**
- Consumes: existing private `update-file*` in `files_update.clj`; `files/check-edition-permissions!`; `db/xact-lock!`.
- Produces: public `(files-update/apply-changes! cfg {:keys [id profile-id changes features session-id expected-revn skip-validate]})` returning `{:revn <new revn after this apply>}`. `cfg` must carry a live `::db/conn` (caller owns the transaction).

- [ ] **Step 1: Write failing tests** in `backend/test/backend_tests/mcp_design_ops_test.clj`:
  - Seed a profile, team, project, file via `th/create-profile*` and `th/command! {::th/type :create-file ...}`; get `page-id` from `(get-in (th/command! {::th/type :get-file ::rpc/profile-id (:id prof) :id file-id}) [:result :data :pages])` first page.
  - `apply-changes-increments-revn`: call `apply-changes!` inside `db/tx-run!` with an `:add-page` change (`cb/add-empty-page`); assert returned `:revn` equals old revn + 1 and a reloaded file has the new page.
  - `apply-changes-rejects-stale-expected-revn`: call with `:expected-revn 0` on a file whose revn is 1; assert thrown exception data has `:code :revn-conflict` and the reloaded file still has the old revn.
  - `apply-changes-rejects-other-profile`: call with a second profile that has no relation to the file; assert an exception is thrown (permission denied) and file unchanged.

- [ ] **Step 2: Run tests to verify failure**

Run: `cd backend && PENPOT_FLAGS="enable-backend-asserts" clojure -M:dev:test --focus backend-tests.mcp-design-ops-test > /tmp/mcp-apply.log 2>&1`
Expected: FAIL (`apply-changes!` unresolved).

- [ ] **Step 3: Implement `apply-changes!`**

In `files_update.clj` add the public function: call `files/check-edition-permissions!`, `db/xact-lock!` on the file id, load the undecoded file with `get-file`, raise `{:type :validation :code :revn-conflict}` when `expected-revn` is given and differs from `(:revn file)`, then call `update-file*` with the current `:revn`, `:vern`, `:features` (defaulting to `(:features file)`), `:changes`, `:session-id` (default `(uuid/next)`). Return `{:revn (inc (:revn file))}`.

- [ ] **Step 4: Run tests to verify pass**

Same focus command > `/tmp/mcp-apply.log 2>&1`; expected PASS.

- [ ] **Step 5: Format, lint, commit-if-asked** as in Task 1.

---

### Task 3: Design ops engine, pages and `mcp-apply-design-ops`

**Files:**
- Create: `backend/src/app/mcp/design.clj`
- Create: `backend/src/app/rpc/commands/mcp.clj`
- Modify: `backend/src/app/rpc.clj` (add `'app.rpc.commands.mcp` to `resolve-methods` list)
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`

**Interfaces:**
- Consumes: `files-update/apply-changes!`, `app.common.files.changes-builder` (`empty-changes`, `add-empty-page`, `mod-page`, `del-page`, `move-page`), `app.binfile.common/get-file`, `app.common.types.page/make-empty-page`.
- Produces:
  - RPC command `:mcp-apply-design-ops` params `{:file-id uuid :ops [op...] :expected-revn? int :session-id? uuid}`, result `{:revn int :results [{:index int :op string :ref? string :id? uuid}]}`
  - `app.mcp.design/schema:op` and `(app.mcp.design/apply-ops! cfg {:keys [file-id profile-id ops expected-revn session-id]})`.
  - Op map form: kebab-case keys; `:op` is a keyword (string accepted and keywordized); add ops may carry `:ref` string label; every shape/page id field may be a UUID value or string, and a string equal to a `:ref` label resolves to that op's allocated UUID.

- [ ] **Step 1: Write failing tests** in `rpc_mcp_design_test.clj` (new namespace, same fixtures):
  - `add-page-creates-page-and-returns-ref-to-id`: command `:mcp-apply-design-ops` with `:ops [{:op :add-page :name "Second" :ref "p2"}]`; assert result `:revn` = old+1, `:results` has `:ref "p2"` and uuid `:id`; reloaded file has page named "Second" with that id.
  - `rename-page-updates-name`: `{:op :rename-page :page-id "<id>" :name "Renamed"}`; reloaded page name is "Renamed".
  - `reorder-page-moves-index`: create two pages, reorder first to index 1; reloaded `:data :pages` order changed.
  - `delete-page-removes-page`: delete the second page; reloaded file has one page.
  - `unknown-op-is-validation-error`: `{:op :nope}` returns error with `:type :validation` and file revn unchanged.
  - `missing-ref-target-fails-whole-batch`: a batch adding a page then a shape referring to parent ref `"missing"` (after Task 4 exists; for Task 3 use an op referencing unknown `:page-id` label) fails validation and leaves the file untouched (revn unchanged, page not created).
  - `stale-expected-revn-rejected`: pass wrong `:expected-revn`; assert `:revn-conflict`.

- [ ] **Step 2: Run tests to verify failure**

Run: `cd backend && PENPOT_FLAGS="enable-backend-asserts" clojure -M:dev:test --focus backend-tests.rpc-mcp-design-test > /tmp/mcp-design.log 2>&1`; expected FAIL (command not found).

- [ ] **Step 3: Implement engine and command**

In `design.clj`:
  - allocate UUIDs for every op with `:ref` up front, build `refs` map ref→uuid.
  - `apply-ops!`: inside caller's transaction: `files/check-edition-permissions!`, `db/xact-lock!`, load realized file with `bfc/get-file` (opts `:lock-for-update? true`), verify `expected-revn` against `(:revn file)`, run `build-changes` over ops sequentially against the file's `:data` (`pages-index`), return `{:changes ... :results ...}`; then call `files-update/apply-changes!` with those changes and return `{:revn (:revn result) :results results}`.
  - `build-changes` starts from `(cb/empty-changes it)`; for page ops use `(cb/add-empty-page changes id name)`, `(cb/mod-page changes {:name name})` with page from `pages-index` (set via `with-page`), `(cb/del-page changes id)` (check signature in `changes_builder.cljc`), and `(cb/move-page changes id index prev-index)`.
  - resolve id args: string matching a ref → mapped uuid; else `uuid/parse*`.
  - Raise structured validation errors (`ex/raise :type :validation :code :invalid-op :hint ...`) for unknown ops, missing ids, unknown pages.
In `commands/mcp.clj`: define `schema:params` using `design/schema:op`; `sv/defmethod ::mcp-apply-design-ops` with `::db/transaction true`, `::sm/params`, calling `design/apply-ops!` with `::rpc/profile-id`. Register namespace in `rpc.clj`.

- [ ] **Step 4: Run tests to verify pass**; run existing `rpc-file-test` too to catch regressions.

- [ ] **Step 5: Format, lint, commit-if-asked.**

---

### Task 4: Shape creation ops (board, rectangle, ellipse, text, path)

**Files:**
- Modify: `backend/src/app/mcp/design.clj`
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`

**Interfaces:**
- Consumes: `app.common.types.shape/setup-shape`, `app.common.types.text/change-text`, `app.common.files.changes-builder/add-object` (`with-page`, `with-objects`), `app.common.uuid/zero`.
- Produces ops (all take `:page-id`, optional `:ref`, `:parent-id`, `:name`):
  - `:add-board` `{:x :y :width :height :name? :fills?}` → frame
  - `:add-rectangle`, `:add-ellipse` same keys → `:rect` / `:circle`
  - `:add-text` `{:x :y :width :height :text :font-size? :font-family? :font-weight? :fills? :grow-type?}` (`:grow-type` defaults `"fixed"`)
  - `:add-path` `{:x :y :width :height :content?}` (default two-point line content; string commands converted to keywords)

- [ ] **Step 1: Write failing tests**:
  - `add-board-then-rectangle-inside-it-in-one-batch`: ops `[{:op :add-board :page-id pid :ref "card" :x 0 :y 0 :width 300 :height 200 :name "Card"} {:op :add-rectangle :page-id pid :parent-id "card" :ref "box" :x 10 :y 20 :width 100 :height 50 :fills [{:fill-color "#FF0000" :fill-opacity 1}]}]`; reload file: board exists as `:frame` with child `box`, box has `:parent-id` board id, `:frame-id` board id, selrect x=10 y=20 width=100 height=50, fill color preserved.
  - `add-ellipse-and-path`: created types `:circle` and `:path`; path has `:content` and selrect.
  - `add-text-sets-content-and-bounds`: shape type `:text`, `:grow-type :fixed`, bounds match width/height, `:content` contains the given string (walk paragraph children text).
  - `add-shape-without-page-id-is-validation-error` and `add-shape-with-unknown-page-id-is-validation-error`.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement**

Extend `schema:op` with the five op maps. In `build-changes`: pick page from `pages-index` (via resolved `:page-id`), create changes with `(-> (cb/empty-changes it) (cb/with-page page) (cb/with-objects (:objects page)))`. Resolve `:parent-id` against refs/uuids; compute `:parent-id` (default `uuid/zero`) and `:frame-id` (parent id if parent type is `:frame`/`:frame-dark`? use `cfh/frame-shape?` from `app.common.files.helpers`, else `(:frame-id parent)` or `uuid/zero`). Build the shape with `cts/setup-shape` including `:id`, `:type`, `:x`, `:y`, `:width`, `:height`, `:name`, `:parent-id`, `:frame-id`; for text apply `(update :content txt/change-text text)` and merge font attrs; for path convert `:command` strings with `keyword`. Call `(cb/add-object changes shape)`. Record result `{:index i :op (name op) :ref ref? :id id}`.

- [ ] **Step 4: Run tests to verify pass.**

- [ ] **Step 5: Format, lint, commit-if-asked.**

---

### Task 5: Shape mutation ops (update, delete, reparent, reorder)

**Files:**
- Modify: `backend/src/app/mcp/design.clj`
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`

**Interfaces:**
- Consumes: `app.common.files.changes-builder/update-shapes`, `remove-objects` (check exact name/signature in `changes_builder.cljc`), `change-parent`, `set-text-content`, `app.common.geom.modifiers/set-objects-modifiers`, `app.common.types.modifiers/change-dimensions-modifiers` + `move-modifiers`, `app.common.geom.shapes/transform-shape`.
- Produces ops:
  - `:update-shape` `{:shape-id :attrs {...}}` where attrs is a map of shape attribute keywords with kebab-case keys; allowed: `:name :x :y :width :height :rotation :opacity :hidden :blocked :blend-mode :fills :strokes :shadows :blur :border-radius :border-radius-top-left :border-radius-top-right :border-radius-bottom-right :border-radius-bottom-left :constraints-horizontal :constraints-vertical :grow-type :characters :font-size :font-family :font-weight :font-id :font-variant-id :font-style :align :vertical-align :line-height :letter-spacing :text-transform :text-decoration`. Unknown attrs raise `:invalid-op`.
  - `:delete-shape` `{:page-id :shape-id}`
  - `:reparent-shape` `{:page-id :shape-id :parent-id :index?}`
  - `:reorder-shape` `{:page-id :shape-id :index}`

- [ ] **Step 1: Write failing tests**:
  - `update-shape-styles`: on a rectangle, update `:fills`, `:name`, `:opacity`; reloaded shape reflects values.
  - `update-shape-geometry-resizes`: set `:width` to 250; reloaded selrect width 250 and x unchanged.
  - `update-text-characters`: create text, update `:characters` to "Hello"; reloaded content contains "Hello".
  - `update-shape-rejects-unknown-attr`: attrs `{:not-an-attr 1}` → validation error, file unchanged.
  - `delete-shape-removes-it`: shape gone from page objects.
  - `reparent-moves-shape-under-new-parent`: rect moved from root into board; `:parent-id` updated.
  - `reorder-shape-changes-child-order`: board with two children, reorder second to index 0; children vector order changes.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement**

- Non-geometry attrs: `(cb/update-shapes changes [id] (fn [shape] (merge shape attrs*)) {:attrs (set (keys attrs))})` after rebuilding derived fields with `cts/setup-shape` where needed (fills/strokes kept as given).
- Text `:characters`: use `(cb/set-text-content changes id (txt/change-text (:content shape) value) (:content shape))` and remove `:characters` from attrs.
- Geometry (`:x :y :width :height :rotation`): build modifier tree entries using `ctm/change-dimensions-modifiers` (width/height) and `ctm/move-modifiers`/`ctm/rotation-modifiers` (position/rotation), run `gm/set-objects-modifiers` over the page objects, then apply `(gsh/transform-shape shape modifier)` through `cb/update-shapes` with attrs limited to derived geometry keys + `:x :y :width :height :rotation :selrect :points :transform :transform-inverse :grow-type :position-data`, and call `cb/resize-parents` when needed.
- Delete via `cb/remove-objects`, reparent/reorder via `cb/change-parent` with resolved parent id (`uuid/zero` for page root) and index.

- [ ] **Step 4: Run tests to verify pass.**

- [ ] **Step 5: Format, lint, commit-if-asked.**

---

### Task 6: Backend read commands

**Files:**
- Create: `backend/src/app/mcp/read.clj`
- Modify: `backend/src/app/rpc/commands/mcp.clj`
- Test: `backend/test/backend_tests/rpc_mcp_read_test.clj`

**Interfaces:**
- Consumes: `bfc/get-file` (decoded), `files/check-read-permissions!` or `bfc/get-file-permissions` + permission predicate, `app.common.files.helpers` (`get-children-ids` etc.).
- Produces:
  - `(read/metadata cfg {:keys [file-id profile-id page-id node-id depth max-nodes]})` → `{:revn int :file-name string :pages [{:id :name}] :tree node? :truncated bool :omitted-ids [string]}`
  - `(read/design-context cfg {...same...})` → `{:revn int :node node :truncated bool :omitted-ids [string]}`
  - `(read/token-defs cfg {:keys [file-id profile-id]})` → `{:revn int :sets [...] :themes [...] :tokens [...]}`
  - node map keys: `:id :type :name :bounds {:x :y :width :height} :parent-id? :children?`, plus in design-context: `:fills :strokes :opacity :hidden :blocked :rotation :radius? :text? {:characters :font-size :font-family :font-weight :grow-type} :layout? {:type} :tokens? :component-id?`.
  - RPC commands: `:mcp-get-metadata`, `:mcp-get-design-context`, `:mcp-get-token-defs` with params `{:file-id uuid :page-id? uuid :node-id? uuid :depth? int :max-nodes? int}` (token-defs only `:file-id`). Required anchor: metadata accepts file-only (returns page list, no tree) or page/node; design-context requires `:page-id` or `:node-id`.

- [ ] **Step 1: Write failing tests** in `rpc_mcp_read_test.clj`:
  - seed file with a page, a board and a text child via `:mcp-apply-design-ops` from Tasks 3–4.
  - `metadata-returns-page-outline-and-revn`: file-only call returns `:pages` list and `:revn`; page call returns tree with board and text.
  - `metadata-respects-depth`: `:depth 1` on page root returns board children omitted, `:truncated true` and `:omitted-ids` containing the text id.
  - `metadata-respects-max-nodes`: with `:max-nodes 1` the tree is truncated with `:truncated true`.
  - `design-context-includes-styles-and-text`: returns fills/opacity and text characters/font-size for the text node.
  - `read-denied-for-unrelated-profile`: second profile calling metadata gets a permission error.
  - `token-defs-returns-empty-collections-for-new-file`: returns `:sets [] :themes [] :tokens []` (or shape matching a file's tokens-lib when present).

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement `read.clj` and commands**

Load file with `bfc/get-file`; permission check using `bfc/get-file-permissions` and `check-read-permissions!` pattern from `files.clj`; locate page objects (`(get-in file [:data :pages-index page-id :objects])`); resolve node by id; recursive serializer with depth and node budget; when budget/depth cut, add ids to `:omitted-ids` and set `:truncated true`. For token defs read `(get-in file [:data :tokens-lib])` and flatten sets/themes/tokens into plain maps. Register commands with `sv/defmethod` and `::sm/params`.

- [ ] **Step 4: Run tests to verify pass.**

- [ ] **Step 5: Format, lint, commit-if-asked.**

---

### Task 7: Exporter accepts access tokens

**Files:**
- Modify: `exporter/src/app/auth.cljs`
- Modify: `exporter/src/app/http.cljs`
- Modify: `exporter/src/app/wasm/render.cljs`
- Modify: `exporter/src/app/handlers/resources.cljs`
- Modify: `backend/src/app/rpc.clj` (add `[actoken/authz cfg]` to the management routes middleware)
- Test: `exporter/test/exporter_tests/auth_test.cljs`

**Interfaces:**
- Consumes: backend `get-profile` RPC; `app.config/get-internal-uri`.
- Produces:
  - `app.auth/resolve-auth [token]` → Promise of `{:profile-id uuid :type :token|:session}` or nil; `resolve-profile-id` and `require-profile-id` keep their current signatures and delegate.
  - `app.auth/auth-headers [token auth-type]` → JS object: for `:token` type `{"Authorization" (str "Token " token)}`; for `:session` existing headers.
  - exporter HTTP `wrap-auth` reads `Authorization: Token <token>` header before the `auth-token` cookie and stores it as `:request/auth-token`.
  - wasm `rpc-headers` / `asset-headers` and resource upload use `auth-headers` according to the resolved type.

- [ ] **Step 1: Write failing test** `auth_test.cljs`:
  - `auth-headers uses Token header for access tokens`: `(auth-headers "tok" :token)` equals `{"Authorization" "Token tok"}`.
  - `auth-headers keeps Bearer for session tokens`: `(auth-headers "tok" :session)` has `Authorization "Bearer tok"`.
  - `asset-headers uses Authorization Token for access tokens and Cookie for session tokens` (call the exported helper from `wasm/render` or move that helper into `app.auth`).

- [ ] **Step 2: Run test to verify failure** (`cd exporter && pnpm run test > /tmp/exporter-auth.log 2>&1`).

- [ ] **Step 3: Implement**

`resolve-auth`: try backend `get-profile` with `Authorization: Token <token>`; if 200 and profile-id is non-zero/non-anonymous return `{:profile-id id :type :token}`; else try `Cookie auth-token=<token>` and return `{:profile-id id :type :session}`; memoize by token as today. Update `wasm/render.cljs` headers functions and `resources.cljs` `upload-resource` to resolve auth (once per render/upload) and select headers. In `backend/src/app/rpc.clj` management route middleware add `[actoken/authz cfg]` so management requests with `Authorization: Token` resolve `::rpc/profile-id`. In exporter `http.cljs` make `wrap-auth` prefer an `Authorization: Token` header over the cookie.

- [ ] **Step 4: Run tests to verify pass** and `cd exporter && pnpm run lint:clj && pnpm run check-fmt:clj > /tmp/exporter-lint.log 2>&1`; run backend `http-management-test` and `mcp-token-auth-test`.

- [ ] **Step 5: Commit-if-asked.**

---

### Task 8: MCP server `PenpotApiClient` and backend tool base

**Files:**
- Modify: `mcp/packages/server/package.json` (add `transit-js` dependency and its types as needed)
- Create: `mcp/packages/server/src/PenpotApiClient.ts`
- Create: `mcp/packages/server/src/tools/PenpotApiTool.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts`
- Test: `mcp/packages/server/src/PenpotApiClient.test.ts`

**Interfaces:**
- Consumes: `process.env.PENPOT_API_URI` (default `http://localhost:6060`), `process.env.PENPOT_EXPORTER_URI` (default `http://localhost:6061`), `PenpotMcpServer.getSessionContext()?.userToken`.
- Produces:
  - `class PenpotApiError extends Error { readonly type?: string; readonly code?: string; readonly hint?: string }`
  - `class PenpotApiClient { constructor(apiUri: string, exporterUri: string); call<T = unknown>(userToken: string, command: string, params?: Record<string, unknown>): Promise<T>; fetchAsset(userToken: string, assetPath: string): Promise<Uint8Array>; exportShapes(userToken: string, params: Record<string, unknown>): Promise<Record<string, unknown>>; }` — `call` posts Transit JSON to `${apiUri}/api/rpc/command/${command}` with `Authorization: Token ${userToken}`, converts camelCase keys to kebab-case Transit keywords, normalizes response (keyword/uuid/set → string/string/array); `exportShapes` posts Transit to `${exporterUri}/api/export`; `fetchAsset` GETs `${apiUri}${assetPath}` with `Authorization: Token`.
  - `abstract class PenpotApiTool<TArgs extends object> extends Tool<TArgs>` with `protected callPenpot<T>(command: string, params?: Record<string, unknown>): Promise<T>` (throws clear error when no `userToken` is in session context: "No Penpot user token in this request; connect with ?userToken=<MCP token from Settings → Integrations>").
  - `PenpotMcpServer.penpotApiClient: PenpotApiClient` public readonly; registered tools include the new backend tools.

- [ ] **Step 1: Write failing unit tests** in `PenpotApiClient.test.ts` using a local `node:http` stub server:
  - `call sends Authorization Token header and transit keyword keys`: assert method/path `/api/rpc/command/get-project-files`, header `authorization: Token abc`, body contains `~:project-id` and value.
  - `call maps backend error to PenpotApiError`: stub returns 400 with transit body `{:type "~:validation" :code "~:not-found" :hint "x"}`; assert error instance carries type/code/hint.
  - `call normalizes transit response`: stub returns map with keyword keys and a string uuid; assert plain object with string keys and string id.
  - `missing user token raises clear error`: call with empty token throws the message above.

- [ ] **Step 2: Run tests to verify failure** (`cd mcp && pnpm --filter mcp-server test > /tmp/mcp-client.log 2>&1`).

- [ ] **Step 3: Implement** `PenpotApiClient.ts`, `PenpotApiTool.ts`; in `PenpotMcpServer.ts` construct `this.penpotApiClient = new PenpotApiClient(...)` from env; register new tool instances in `initTools()` (list added in Tasks 9–13; start with an empty backend tool list placeholder not needed — add tools as they appear).

- [ ] **Step 4: Run tests to verify pass** and `pnpm --filter mcp-server run types:check > /tmp/mcp-types.log 2>&1`.

- [ ] **Step 5: Format, commit-if-asked.**

---

### Task 9: MCP workspace tools (teams, projects, files)

**Files:**
- Create: `mcp/packages/server/src/tools/TeamTools.ts`
- Create: `mcp/packages/server/src/tools/ProjectTools.ts`
- Create: `mcp/packages/server/src/tools/FileTools.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts` (register tools)
- Test: `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes: `PenpotApiTool`, existing RPC commands `get-teams`, `get-projects`, `get-project-files`, `get-file-info`, `create-file`, `create-project`, `rename-file`, `rename-project`, `delete-file`, `delete-project`, `duplicate-file`, `search-files`, `get-file`.
- Produces tools (zod schemas, camelCase args):
  - `list_teams()` → `get-teams`
  - `list_projects({teamId})` → `get-projects` `{team-id}`
  - `list_files({projectId})` → `get-project-files` `{project-id}`
  - `get_file({fileId, features?})` → `get-file` `{id: fileId}`
  - `create_file({projectId, name, isShared?})` → `create-file` `{project-id, name, is-shared}`
  - `create_project({teamId, name})` → `create-project` `{team-id, name}`
  - `rename_file({fileId, name})` → `rename-file` `{id: fileId, name}`
  - `rename_project({projectId, name})` → `rename-project` `{id: projectId, name}`
  - `delete_file({fileId})` → `delete-file` `{id: fileId}`
  - `delete_project({projectId})` → `delete-project` `{id: projectId}`
  - `duplicate_file({fileId, name?})` → `duplicate-file` `{file-id, name}`
  - `search_files({teamId, searchTerm?})` → `search-files` `{team-id, search-term}`
  All return JSON text via `TextResponse(JSON.stringify(result, null, 2))`.

- [ ] **Step 1: Write failing HTTP test** `BackendTools.http.test.ts` following `PenpotMcpServer.http.test.ts`: start a stub Penpot API HTTP server and `new PenpotMcpServer(true)` with `PENPOT_API_URI` pointing at it; connect an MCP client over Streamable HTTP with `?userToken=test-token` (or use the modernRequest helper style); call `tools/list` and assert the tool names exist; call `create_file` with `{projectId:"11111111-1111-1111-1111-111111111111", name:"Demo"}` and assert the stub received `POST /api/rpc/command/create-file` with `Authorization: Token test-token` and transit body containing keyword key `~:project-id`, and the tool response text is the stub's JSON result.
  Also assert `tools/list` works without any plugin connection (no WebSocket session).

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement the three tool files and register in `PenpotMcpServer.initTools()`.**

- [ ] **Step 4: Run tests to verify pass; type check.**

- [ ] **Step 5: Format, commit-if-asked.**

---

### Task 10: MCP sharing and comment tools

**Files:**
- Create: `mcp/packages/server/src/tools/ShareTools.ts`
- Create: `mcp/packages/server/src/tools/CommentTools.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts`
- Test: `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes: existing RPC commands `create-share-link`, `delete-share-link`, `get-comment-threads`, `create-comment-thread`, `create-comment`, `update-comment-thread`.
- Produces tools:
  - `create_share_link({fileId, pageIds, whoComment, whoInspect})` → `create-share-link` `{file-id, pages: pageIds, who-comment, who-inspect}`
  - `delete_share_link({shareLinkId})` → `delete-share-link` `{id}`
  - `get_comments({fileId})` → `get-comment-threads` `{file-id}`
  - `create_comment_thread({fileId, pageId, frameId, position:{x,y}, content})` → `create-comment-thread` `{file-id, page-id, frame-id, position, content}`
  - `reply_comment({threadId, content})` → `create-comment` `{thread-id, content}`
  - `resolve_comment_thread({threadId, isResolved})` → `update-comment-thread` `{id, is-resolved}`

- [ ] **Step 1: Write failing tests** in `BackendTools.http.test.ts` extending the stub for `create-share-link` and `get-comment-threads`; assert request paths, params, and that the token header is present.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement and register.**

- [ ] **Step 4: Run tests to verify pass; type check.**

- [ ] **Step 5: Format, commit-if-asked.**

---

### Task 11: MCP design-read tools

**Files:**
- Create: `mcp/packages/server/src/tools/DesignReadTools.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts`
- Test: `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes: backend RPC commands from Task 6.
- Produces tools:
  - `get_metadata({fileId, pageId?, nodeId?, depth?, maxNodes?})` → `mcp-get-metadata` `{file-id, page-id, node-id, depth, max-nodes}`
  - `get_design_context({fileId, pageId?, nodeId?, depth?, maxNodes?})` → `mcp-get-design-context`
  - `get_variable_defs({fileId})` → `mcp-get-token-defs`

- [ ] **Step 1: Write failing tests** stubbing the three commands; assert params are forwarded (kebab keys) and the response text parses to the stub result including `revn` and `truncated`.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement and register.**

- [ ] **Step 4: Run tests to verify pass; type check.**

- [ ] **Step 5: Format, commit-if-asked.**

---

### Task 12: MCP `get_screenshot` tool

**Files:**
- Create: `mcp/packages/server/src/tools/ScreenshotTool.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts`
- Test: `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes: `PenpotApiClient.exportShapes`, `PenpotApiClient.fetchAsset`, `PNGResponse`; exporter params from `export_shapes.clj` (`cmd`, `wait`, `is-wasm`, `profile-id` resolved by exporter auth, `exports` with `file-id`, `page-id`, `object-id`, `type`, `scale`, `suffix`, `name`).
- Produces tool:
  - `get_screenshot({fileId, pageId, nodeId?, format? "png"|"svg", scale?})` → calls exporter `/api/export` with `is-wasm: true`, `wait: true`; takes the returned `:uri`, extracts the `/assets/by-id/...` path, fetches bytes via `fetchAsset`, returns `PNGResponse` for png or `TextResponse` with decoded SVG text for svg. If exporter is unreachable or returns error, throw a clear error naming the exporter.
  - Need the exporter to know the caller profile id: `create-comment` no; exporter `handlers.cljs` resolves profile-id from auth token (Task 7), so the `profile-id` param can be omitted only if `handlers.cljs` passes resolved profile-id when params lacks it — verify and, if it requires `profile-id` in params, set it by calling `get-profile` RPC first in the tool (`PenpotApiClient.call("get-profile")` returns `{:id}`).

- [ ] **Step 1: Write failing tests**:
  - stub `/api/export` on the exporter stub returning `{:uri "http://localhost:9001/assets/by-id/abc" :filename "shot.png" :mtype "image/png"}`, stub `/assets/by-id/abc` returning PNG bytes; assert tool result has one image content block with `mimeType image/png` and base64 payload matching the bytes; assert exporter request body contains `~:is-wasm true` and `~:cmd "~:export-shapes"`.
  - `exporter unreachable returns clear error`: point exporter URI at a closed port; assert tool result text mentions the exporter.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement and register.** Ensure `PenpotApiClient.exportShapes` encodes `:cmd`, `:type`, `:is-wasm` etc. with the keyword/boolean encoding backend expects.

- [ ] **Step 4: Run tests to verify pass; type check.**

- [ ] **Step 5: Format, commit-if-asked.**

---

### Task 13: MCP design-write tools and instructions update

**Files:**
- Create: `mcp/packages/server/src/tools/DesignWriteTools.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts`
- Modify: `mcp/packages/server/data/initial_instructions.md` and `mcp/packages/server/data/base_instructions.md`
- Test: `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes: backend `mcp-apply-design-ops` (Tasks 3–5) and `mcp-get-metadata`.
- Produces tools (each sends one op unless noted):
  - `create_page({fileId, name, ref?})` → `{:op "add-page" :name :ref}`
  - `rename_page({fileId, pageId, name})` → `{:op "rename-page" :page-id :name}`
  - `delete_page({fileId, pageId})` → `{:op "delete-page" :page-id}`
  - `reorder_page({fileId, pageId, index})` → `{:op "reorder-page" :page-id :index}`
  - `create_board({fileId, pageId, x, y, width, height, name?, parentId?, fills?, ref?})` → `{:op "add-board" ...}`
  - `create_rectangle`, `create_ellipse` same shape
  - `create_text({fileId, pageId, x, y, width, height, text, fontSize?, fontFamily?, fontWeight?, fills?, parentId?, ref?})` → `{:op "add-text" ...}`
  - `create_path({fileId, pageId, x, y, width, height, content?, parentId?, ref?})` → `{:op "add-path" ...}`
  - `update_shapes({fileId, ops: [{shapeId, attrs}]})` → one batch of `:update-shape` ops (accepts camelCase attrs mapped to kebab)
  - `delete_shapes({fileId, pageId, shapeIds})` → batch of `:delete-shape` ops
  - `reparent_shape({fileId, pageId, shapeId, parentId, index?})` → `:reparent-shape`
  - `reorder_shape({fileId, pageId, shapeId, index})` → `:reorder-shape`
  - `apply_design_ops({fileId, ops, expectedRevn?})` → passes ops through after validating each op keyword is in the allowed set; escape hatch for multi-op batches.
  All send `expected-revn` only when the caller supplies `expectedRevn`; return the backend result JSON.

- [ ] **Step 1: Write failing test** in `BackendTools.http.test.ts`: call `create_page` with fake id and assert stub receives `/api/rpc/command/mcp-apply-design-ops`, body has `~:ops` with an op whose `~:op` is `"add-page"`, `~:file-id`, and tool result contains `revn`.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement the tools and register them.** Update `initial_instructions.md` with a "Server-side tools" section: these tools work with no open file; give the read-then-write flow (get_metadata → create_page/create_board → update_shapes), note `revn`/`expected-revn`, and say the plugin tools still need a connected tab. Update `base_instructions.md` to mention both tool families.

- [ ] **Step 4: Run tests to verify pass; type check.**

- [ ] **Step 5: Format, commit-if-asked.**

---

### Task 14: Deployment config and docs

**Files:**
- Modify: `docker/images/docker-compose.yaml` (`penpot-mcp` environment: `PENPOT_API_URI: http://penpot-backend:6060`, `PENPOT_EXPORTER_URI: http://penpot-exporter:6061`)
- Modify: `mcp/README.md` (configuration table rows for `PENPOT_API_URI` and `PENPOT_EXPORTER_URI`; short note that server-side tools need `?userToken=<MCP token>` and `enable-mcp`)
- Modify: `mcp/packages/server/README.md` if it lists env vars

**Interfaces:**
- Consumes: env names from Task 8.
- Produces: documented and wired deployment config.

- [ ] **Step 1: Edit the files.**

- [ ] **Step 2: Verify**

Run: `cd mcp && pnpm run fmt:check && pnpm run build && pnpm --filter mcp-server run types:check > /tmp/mcp-build.log 2>&1`; expected exit 0.
Run: `cd mcp && pnpm --filter mcp-server test > /tmp/mcp-test.log 2>&1`; expected PASS.

- [ ] **Step 3: Commit-if-asked.**

---

## Deferred to later plans

- Phase 2 (spec "Design depth"): flex/grid layout ops and server-side layout recalculation, group, clone, SVG import, components, library colors/typographies, tokens, media uploads, snapshots/versions.
- Phase 3: code-generation tools (CSS/HTML/SVG), design-from-UI.
- Text auto-width measurement (spec known gap): remains fixed-bounds in Phase 1.
