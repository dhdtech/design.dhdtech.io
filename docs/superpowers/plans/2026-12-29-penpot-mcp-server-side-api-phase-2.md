# Server-side Penpot API — Phase 2 (Design depth) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Extend the server-side Penpot API with the remaining design operations: layout systems, grouping, cloning, SVG import, components and library assets, tokens, media, and snapshots/library tools.

**Architecture:** All domain logic stays in backend Clojure under `app.mcp.*`, reusing `common` change builders and logic namespaces. Where a builder lives only in frontend ClojureScript (grouping), the pure logic moves to `common` `.cljc` and both frontend and backend consume it. One atomic `mcp-apply-design-ops` batch still applies every design mutation; a shared layout-reflow pass runs after each batch. The TS MCP server stays a thin protocol layer.

**Tech Stack:** Clojure, ClojureScript (`common`), TypeScript/Node MCP server, Transit JSON, Malli.

**Spec:** `docs/superpowers/specs/2026-12-29-penpot-mcp-server-side-api-design.md`

**Phase 1:** `docs/superpowers/plans/2026-12-29-penpot-mcp-server-side-api.md` (complete; its interfaces are the base here).

## Global Constraints

- Never `git push`, force-push, or touch git remotes (`AGENTS.md`); do not run git commits unless the user asked in the session.
- Never pipe test output to `head`/`tail`/`grep`; redirect to a file first.
- Every design mutation runs through `files/check-edition-permissions!`, the file row lock, `expected-revn` conflict check and `update-file` validation flags — no shortcut.
- Every design op batch is one atomic revision bump; a failed op writes nothing.
- Operation/schema validation failures raise `:type :validation :code :invalid-op` (or a specific code) with a `:hint`.
- MCP tool arguments are camelCase; `PenpotApiClient` converts keys to kebab-case Transit keywords; new backend schemas accept string or keyword op names and normalize with `keyword`.
- Tools extend `PenpotApiTool`, call `callPenpot`, and return `jsonResponse(result)`.
- Backend tests: `cd backend && PENPOT_FLAGS="enable-backend-asserts" clojure -M:dev:test --focus <ns>`; MCP: `pnpm exec tsx --test <file>` from `mcp/packages/server`; format/lint per module.
- Text auto-width/auto-height measurement stays out of scope (known spec gap).

## Review Focus

- **Failed op inside a layout/component/SVG batch** leaves the file untouched and revn unchanged; test in Task 1, Task 5 and Task 6.
- **Layout reflow on nested containers** computes positions for descendants in child order and does not move shapes outside the affected tree; test in Task 2.
- **Component instantiation with a connected library** resolves the library data from another file, not only the local file; test in Task 6.
- **Token reference cycle or missing reference** raises a validation error before any write; test in Task 7.
- **Unsupported or oversized media** is rejected by backend validation and the tool reports the error; test in Task 8.

---

### Task 1: Layout configuration ops

**Files:**
- Modify: `backend/src/app/mcp/design.clj`
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`

**Interfaces:**
- Consumes: `app.common.types.shape.layout` (`ctl`), `app.common.files.changes-builder/update-shapes`, `app.common.uuid/zero`.
- Produces ops (added to `known-op-names` and `schema:op`):
  - `:set-layout` `{:op :set-layout :shape-id <id> :layout "flex"|"grid" :attrs {<layout-attr> <value> ...}}` — adds the layout if absent or updates the given attributes.
  - `:remove-layout` `{:op :remove-layout :shape-id}`
  - `:set-child-layout` `{:op :set-child-layout :shape-id :attrs {:absolute? :horizontal-sizing? :vertical-sizing? :min-width? :max-width? :min-height? :max-height? :top-margin? :right-margin? :bottom-margin? :left-margin? :z-index?}}`
  - `:set-grid-cell` `{:op :set-grid-cell :shape-id :row :column :row-span? :column-span?}`
  Attr names are the public Penpot layout attribute names without the `layout-` prefix where unambiguous; map to shape keys via the existing `app.common.types.shape.layout` conventions:
  - layout container: `:layout :flex|:grid`, `:layout-dir`, `:layout-wrap`, `:layout-row-gap`, `:layout-column-gap`, `:layout-gap-type`, `:layout-padding-type`, `:layout-padding {:p1 :p2 :p3 :p4}`, `:layout-align-items`, `:layout-justify-content`, `:layout-align-content`, `:layout-justify-items`, `:layout-horizontal-sizing`, `:layout-vertical-sizing`, `:layout-grid-rows`, `:layout-grid-columns`.
  - child: `:layout-item-absolute`, `:layout-item-h-sizing`, `:layout-item-v-sizing`, `:layout-item-min-w`, `:layout-item-min-h`, `:layout-item-max-w`, `:layout-item-max-h`, `:layout-item-margin {:m1 :m2 :m3 :m4}`, `:layout-item-z-index`.
  - grid cell: `:layout-grid-cells` map entry for the shape (`:row`, `:column`, `:row-span`, `:column-span`, `:area`, `:shapes`).

- [ ] **Step 1: Write failing tests** in `mcp_design_ops_test.clj`:
  - `set-layout-flex-configures-board`: add board then `:set-layout` with `{:layout "flex" :attrs {:dir "row" :row-gap 10 :column-gap 10 :horizontal-sizing "auto" :vertical-sizing "auto"}}`; reloaded board has `:layout :flex`, `:layout-dir :row`, `:layout-row-gap 10`, `:layout-row-gap 10`, and `:layout-horizontal-sizing :auto` (or the matching public keys the common schema uses — assert through `ctl/flex-layout?` and the shape map).
  - `set-layout-grid-configures-rows-columns`: board with grid layout and `:rows`/`:columns` track vectors; reloaded shape satisfies `ctl/grid-layout?` and carries the tracks.
  - `set-child-layout-updates-child-attrs`: child of flex board gets `:layout-item-h-sizing "fill"` and margins; reloaded child has `:layout-item-h-sizing :fill` and margin map.
  - `set-grid-cell-sets-cell`: child of grid board gets row/column; reloaded parent `:layout-grid-cells` entry for the shape contains the row/column.
  - `remove-layout-clears-layout-keys`: layout props removed from a board.
  - `set-layout-unknown-attr-is-validation-error` and `set-layout-on-missing-shape-is-validation-error` leave revn unchanged.

- [ ] **Step 2: Run tests to verify failure**

Run: `cd backend && PENPOT_FLAGS="enable-backend-asserts" clojure -M:dev:test --focus backend-tests.mcp-design-ops-test > /tmp/p2-t1.log 2>&1`
Expected: FAIL (unknown ops).

- [ ] **Step 3: Implement ops in `design.clj`**

Add the op names to `known-op-names`, typed `schema:op` branches, and op handlers in `build-changes`. Use `ctl/initial-flex-layout`/`initial-grid-layout` equivalents or the `shape/layout` initializers from `frontend/src/app/main/data/workspace/shape_layout.cljs` (`initial-flex-layout`, `initial-grid-layout`) — move those two pure maps into `common/src/app/common/types/shape/layout.cljc` if not already there, and build the shape attrs from the op. `:set-layout` on a shape that is not a frame/board must raise `:invalid-op`. Update layout attrs with `cb/update-shapes` limited to the affected keys. For `:set-grid-cell`, update the parent's `:layout-grid-cells` entry for the shape and register the shape id in the cell's `:shapes` vector.

- [ ] **Step 4: Run tests to verify pass; format and lint** (`pnpm run check-fmt:clj && pnpm run lint:clj` from `backend/`).

- [ ] **Step 5: Commit (only if the user asked for commits).**

---

### Task 2: Server-side layout reflow

**Files:**
- Modify: `backend/src/app/mcp/design.clj`
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`

**Interfaces:**
- Consumes: `app.common.types.modifiers/reflow-modifiers`, `app.common.geom.modifiers/set-objects-modifiers`, `app.common.geom.shapes/transform-shape`, existing geometry attr set and `cb/update-shapes`, `cb/update-shapes ... ctl/assign-cells`/`cb/reorder-grid-children`.
- Produces: internal `reflow-changes [changes objects affected-container-ids]` invoked by `build-changes` after every op batch; returns updated changes and affects only containers and descendants inside layout trees.

- [ ] **Step 1: Write failing tests**:
  - `flex-row-reflects-gap-and-sizing`: board `flex`, `dir row`, `row-gap 10`, `column-gap 10`, `horizontal-sizing auto`, `vertical-sizing auto`; two 50x50 rectangles as children; reloaded child positions: first at board x/y, second at x = first x + 50 + 10; board width 110 and height 50 (or matches the layout engine's computed values); assert with `gsh/bounding-box`/selrect.
  - `flex-column-stacks-children`: `dir column`, column-gap 20; second child y = first y + height + 20.
  - `grid-columns-place-children`: board grid with two columns, cell children at (1,1) and (1,2) have increasing x and height per row tracks.
  - `nested-layout-reflows-descendants`: outer flex board containing inner flex board with two children; both levels positioned.
  - `reflow-does-not-touch-unrelated-shapes`: sibling rectangle outside the layout board keeps its exact x/y/width/height.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement reflow**

After all ops are applied into the builder, obtain the updated objects (`cb/lookup-objects`). Collect affected containers: parent chain of every added/updated/deleted/reparented shape plus any shape whose layout keys changed. Build `modif-tree` `{container-id {:modifiers (ctm/reflow-modifiers)}}` for flex/grid containers in that set; run `(gm/set-objects-modifiers modif-tree objects)`; for every shape id in the resulting tree apply `(gsh/transform-shape shape modifier)` via `cb/update-shapes` with the geometry attr set already used by Task 5 of Phase 1 (`derived-geometry-attrs`); run grid `ctl/assign-cells` and `cb/reorder-grid-children` for grid containers. Ensure layout order respects `:layout-dir` reverse variants.

- [ ] **Step 4: Run tests to verify pass; run full `rpc-file-test` and `mcp-design-ops-test` for regressions; format/lint.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 3: Group and ungroup ops

**Files:**
- Create: `common/src/app/common/logic/groups.cljc` (moved pure logic from `frontend/src/app/main/data/workspace/groups.cljs`: `shapes-for-grouping`, `get-empty-groups-after-group-creation`, `prepare-create-group`, `remove-group-changes`, `remove-frame-changes` — keep frontend requiring/re-exporting them)
- Modify: `frontend/src/app/main/data/workspace/groups.cljs` (require the common fns, keep event fns)
- Modify: `backend/src/app/mcp/design.clj`
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`

**Interfaces:**
- Produces ops:
  - `:group` `{:op :group :page-id :shape-ids [ids/refs] :name? :ref?}` → creates a `:group` shape around shapes (common parent/frame), returns group `:id`.
  - `:ungroup` `{:op :ungroup :page-id :shape-id}` → removes group/frame wrapper using common `remove-group-changes`/`remove-frame-changes`.

- [ ] **Step 1: Write failing tests**:
  - `group-wraps-selected-shapes`: two rectangles on a page grouped; reloaded group has `:type :group`, `:shapes` contains both ids in order, selrect is the union, rectangles have `:parent-id` = group id.
  - `ungroup-restores-children-to-parent`: ungroup returns children to the group's parent at the group index and removes group; page has no group id.
  - `group-missing-shape-fails-without-writes`: unknown shape id in `:shape-ids` fails validation and revn unchanged.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement**

Move the pure grouping helpers to `common/src/app/common/logic/groups.cljc` (namespace `app.common.logic.groups`); keep their behavior identical and adjust frontend requires so existing frontend tests pass. In `design.clj` call `groups/prepare-create-group` for `:group` and the remove helpers for `:ungroup`, resolving ids/refs first and validating all shapes exist in the page.

- [ ] **Step 4: Run tests (backend focus + frontend `pnpm run test:quiet` for `groups` test namespaces); format/lint for common/backend/frontend.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 4: Clone shape op

**Files:**
- Modify: `backend/src/app/mcp/design.clj`
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`

**Interfaces:**
- Consumes: `app.common.logic.libraries/generate-duplicate-changes` + `generate-duplicate-changes-update-indices`.
- Produces op `:clone-shape` `{:op :clone-shape :page-id :shape-id :delta-x? :delta-y? :ref?}` → returns new root `:id`.

- [ ] **Step 1: Write failing tests**:
  - `clone-shape-duplicates-tree`: board with rectangle child cloned with `:delta-x 40`; reloaded page has two boards, clone has new id, rectangle child has new id and parent-id = clone board id, clone position shifted by 40 in x, original unchanged.
  - `clone-shape-unknown-id-is-validation-error`: revn unchanged.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement**: load libraries map for the file (`bfc` + `get-resolved-file-libraries` or plain map for local), call `cll/generate-duplicate-changes` with `delta (gpt/point dx dy)` and current `libraries`/`library-data` (file data), then `generate-duplicate-changes-update-indices`; append changes. Return the new shape id from the generated `:add-obj` with matching `:old-id`.

- [ ] **Step 4: Run tests to verify pass; format/lint.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 5: SVG import op

**Files:**
- Modify: `backend/deps.edn` (add `org.clojure/data.xml`)
- Create: `backend/src/app/mcp/svg.clj` (parse SVG string to the clj data shape `shapes-builder` expects)
- Modify: `backend/src/app/mcp/design.clj`
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`

**Interfaces:**
- Consumes: `app.common.files.shapes-builder/create-svg-shapes` (`[svg-data pos objects frame-id parent-id selected center?]`), `app.common.files.shapes-builder/create-svg-children`/`create-svg-root` behavior, `app.common.svg/fix-default-values`/`fix-percents`/`extract-defs`.
- Produces:
  - `(app.mcp.svg/parse-svg [name svg-string])` → map `{:name :tag :attrs :content ...}` with keyword tags and string attrs matching `tubax/xml->clj` output shape.
  - Op `:add-svg` `{:op :add-svg :page-id :svg <string> :x? :y? :parent-id? :name? :ref?}` → returns root shape `:id`.

- [ ] **Step 1: Write failing tests**:
  - `add-svg-creates-shapes-tree`: `"<svg viewBox='0 0 100 50'><rect x='0' y='0' width='100' height='50' fill='#FF0000'/><circle cx='25' cy='25' r='10'/></svg>"` added at (10,20); reloaded page has a root svg/group shape with bounds 100x50 at (10,20), a rectangle and a circle descendant; no error.
  - `malformed-svg-is-validation-error`: invalid XML `"<svg"` raises `:validation/:invalid-op` and leaves revn unchanged.
  - `svg-with-parent-boards-parent`: add-svg with `:parent-id` under an existing board sets parent/frame correctly.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement**

Add `org.clojure/data.xml` to `backend/deps.edn`. Implement `parse-svg` with `clojure.data.xml/parse-str`: map each element to `{:tag (keyword el-tag) :attrs attrs-map :content (map children)}` (strings kept as strings; skip whitespace-only text as tubax does). In `design.clj` run `parse-svg`, then call the same normalization `shapes-builder/create-svg-shapes` performs (`fix-default-values`, `fix-percents`, `extract-defs`, background rect, `create-svg-root`, `create-svg-children`), appending root and children via `cb/add-object` and setting parent/frame ids. Resolve `:parent-id` against refs.

- [ ] **Step 4: Run tests to verify pass; format/lint.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 6: Components and library assets ops

**Files:**
- Modify: `backend/src/app/mcp/design.clj`
- Create: `backend/src/app/mcp/libraries.clj` (helpers to load libraries map, prepare-board wrapper, component ops)
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`

**Interfaces:**
- Consumes: `app.common.logic.libraries` `generate-add-component` (`[changes shapes objects page-id file-id prepare-create-board]`), `generate-instantiate-component` (`[changes objects file-id component-id position page libraries]`), `generate-detach-component` (`[changes id file page-id libraries]`), `cb/add-component`, `cb/update-component`, `cb/delete-component`, `cb/add-color`, `cb/update-color`, `cb/delete-color`, `cb/add-typography`, `cb/update-typography`, `cb/delete-typography`, `bfc/get-file-libraries`, `bfc/get-resolved-file-libraries`.
- Produces ops:
  - `:create-component` `{:op :create-component :page-id :shape-ids [ids/refs] :name? :ref?}` → returns component `:id` and root shape `:id`.
  - `:instantiate-component` `{:op :instantiate-component :page-id :component-id :x :y :parent-id? :ref?}` → returns new shape `:id`.
  - `:detach-component` `{:op :detach-component :page-id :shape-id}`
  - `:delete-component` `{:op :delete-component :component-id}`
  - `:add-library-color` `{:op :add-library-color :name :color :opacity? :ref?}`, `:update-library-color` `{:op :update-library-color :color-id :attrs {:name? :color? :opacity?}}`, `:delete-library-color` `{:op :delete-library-color :color-id}`
  - `:add-library-typography` `{:op :add-library-typography :name :attrs {:font-family :font-id :font-variant-id :font-size :font-weight :line-height :letter-spacing :text-transform :text-decoration} :ref?}`, `:delete-library-typography` `{:op :delete-library-typography :typography-id}`

- [ ] **Step 1: Write failing tests**:
  - `create-component-from-board`: board created, `:create-component`; reloaded file `:data :components` has a component with id, name, `:main-instance-id` board id, `:main-instance-page`; board has `:component-root true` and `:component-id`.
  - `instantiate-component-creates-copy`: instantiate the component on a second page at (200,200); second page has new board shape with `:component-id` and children, main instance untouched.
  - `instantiate-component-from-connected-library`: create a second file as library via `link-file-to-library` (existing RPC) with a component; instantiate from the connected library id in the first file; reloaded first file contains instance shapes (validates libraries map loading).
  - `detach-component-removes-links`: instantiate then detach; instance and descendants have no `:component-id`/`:component-root`.
  - `add-library-color-and-typography`: reloaded `:data :colors`/`:data :typographies` contain the new entries; update/delete work.
  - `delete-component-marks-or-removes` and invalid component id raises validation without writes.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement**

Create `libraries.clj`:
  - `load-libraries [cfg file]` → map `{file-id file-data ...}` for the current file and every linked library (use `bfc/get-file-libraries` + `bfc/get-file`; realize library data).
  - `prepare-create-board` function matching the `generate-add-component` callback contract: when multiple shapes are selected, create a frame around them with `cts/setup-shape` + `cb/add-object` + `cb/change-parent`, using the same shape as frontend `prepare-create-board` (port it from `frontend/src/app/main/data/workspace/libraries.cljs` if needed, placing the pure part in `common/src/app/common/logic/libraries.cljc`).
  - Wire ops in `design.clj`: resolve shape ids, build changes via the common generators, validate component existence before mutation, and collect result ids (component id from the `:add-component` change; shape id from `:add-obj`).

- [ ] **Step 4: Run tests to verify pass; format/lint.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 7: Token catalog ops and token application

**Files:**
- Create: `backend/src/app/mcp/tokens.clj`
- Modify: `backend/src/app/mcp/design.clj`
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`

**Interfaces:**
- Consumes: `app.common.types.tokens-lib` (`make-token-set`, `make-token`, `make-token-theme`, `tokens-lib?`, `TokenSet.tokens` map), `app.common.files.tokens` (`get-tokens-lib`, `update-tokens-lib`, `get-active-sets`, `get-tokens-in-active-sets`, `token-attribute-applied?`), `app.common.files.changes-builder` (`set-tokens-lib`, `set-token-set`, `set-token`, `set-token-theme`).
- Produces:
  - `(app.mcp.tokens/resolve-token-value tokens-by-name token-name)` → literal resolved value or throws `:invalid-op` with `:hint` naming the cycle/missing reference.
  - Ops:
    - `:add-token-set` `{:name :ref?}`
    - `:add-token` `{:set-id :name :type :value :description?}`
    - `:add-token-theme` `{:group :name :sets? [set-names]}`
    - `:set-token-set-active` `{:set-id :active bool}`
    - `:apply-token` `{:shape-id :token-name :properties? [TokenProperty keywords/strings]}`

- [ ] **Step 1: Write failing tests**:
  - `add-token-set-token-and-theme`: create set `"core"`, add color token `"color.primary"` value `"#FF0000"`, add theme group `"default"` with set `"core"`; `mcp-get-token-defs` returns the set, token and theme; reloaded file data `:tokens-lib` has them.
  - `apply-color-token-to-rectangle`: rectangle with empty fills; apply token with properties `["fill"]`; reloaded shape fill color `#FF0000` and `:applied-tokens` contains `{:fill "color.primary"}` (assert against the actual key conventions in `app.common.types.token/schema:applied-tokens`).
  - `apply-token-resolves-reference`: token `"color.accent"` value `"{color.primary}"` resolves to `#FF0000` when applied.
  - `apply-token-cycle-is-validation-error`: `"a"` → `"{b}"`, `"b"` → `"{a}"`; apply raises validation and revn unchanged.
  - `apply-unknown-token-is-validation-error`.
  - `removing-token-binding-by-setting-property`: after apply, `update-shape` sets `:fills`; reloaded shape has no `:applied-tokens` entry for `:fill`.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement**

Build the tokens-lib from the loaded file data (`get-in file [:data :tokens-lib]` or `ctob/make-tokens-lib` when nil), apply the catalog ops through `cb/set-token-set`/`set-token`/`set-token-theme`/`set-tokens-lib` and active-set toggling via `cfo/set-set-active`/`toggle-set-active` on the library data (or write tokens-lib back with `cb/set-tokens-lib`). Implement `resolve-token-value`: parse token values with `cfo/parse-token-value`, follow `{...}` references through the active sets' token map with a visited set; raise `:validation/:invalid-op` on cycle or missing reference. For `:apply-token`, map token type + requested properties to shape attributes using the same mapping tables as Phase 1 `apply-text-styles`/shape attrs (`app.common.types.token` helpers): color → fills/strokes, dimension → x/y/width/height/stroke-width, borderRadius → radii, opacity → `:opacity`, fontSize/fontFamily/fontWeight/letterSpacing → text content styles, etc.; update `:applied-tokens` per the schema. Applying to a property incompatible with the token type raises `:invalid-op`.

- [ ] **Step 4: Run tests to verify pass; format/lint.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 8: Media upload and image ops

**Files:**
- Modify: `backend/src/app/mcp/design.clj`
- Modify: `mcp/packages/server/src/PenpotApiClient.ts` (add `uploadMedia(userToken, fileId, file: { name, mimeType, bytes }): Promise<{id, name, width, height, mtype}>`)
- Create: `mcp/packages/server/src/tools/MediaTools.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts`
- Test: `backend/test/backend_tests/mcp_design_ops_test.clj`, `mcp/packages/server/src/PenpotApiClient.test.ts`, `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes: existing RPC `create-file-media-object-from-url` `{:file-id :is-local true :url :name?}` and multipart endpoint `POST /api/main/methods/upload-file-media-object` with form fields `file-id`, `is-local`, `name`, `content` (file); `app.common.types.fills/create`.
- Produces:
  - Ops `:add-image` `{:op :add-image :page-id :ref? :parent-id? :x :y :width :height :media-id :name? :keep-aspect-ratio?}` and `:set-image-fill` `{:op :set-image-fill :shape-id :media-id :keep-aspect-ratio?}`.
  - MCP tools `upload_image_from_url({fileId, url, name?})` → existing URL RPC; `upload_image({fileId, name, mimeType, dataBase64})` → multipart upload RPC.
  - `PenpotApiClient.uploadMedia` POSTs multipart FormData with `Authorization: Token`, returns decoded media object.

- [ ] **Step 1: Write failing tests**:
  - Backend `add-image-creates-rectangle-with-image-fill`: seed media object via `th/create-file-media-object*` with a media id (or create via `:create-file-media-object-from-url` with a mocked `app.media/download-image`), apply `:add-image`; reloaded shape is `:rect` with bounds and `fills[0].fillImage.id` equal to the media id; `:keep-aspect-ratio` reflected.
  - Backend `set-image-fill-updates-existing-rectangle`: fills replaced with image fill.
  - Backend `add-image-with-unknown-media-id`: validation error (file validation flags off in tests, so validate media id exists in file `:media`/`:file-media-object`? implementation must check `(get-in data [:media media-id])` or media ref map and raise `:invalid-op` when missing).
  - MCP client test: `uploadMedia` sends multipart POST to `/api/main/methods/upload-file-media-object` with Authorization Token and returns normalized media object (stub HTTP server parses body contains `file-id`/`content`).
  - MCP HTTP test: `upload_image_from_url` maps to `/api/rpc/command/create-file-media-object-from-url` with `~:is-local true`; `upload_image` calls multipart endpoint.

- [ ] **Step 2: Run tests to verify failure.**

- [ ] **Step 3: Implement** backend ops in `design.clj` using `types.fills/create` with `:fill-image {:id media-id :width ... :height ... :mtype ... :keep-aspect-ratio ...}` (read media metadata from file's `:media` map; raise if missing). Implement TS `uploadMedia` with `FormData`/`Blob` and `fetch`; add `MediaTools.ts` and register.

- [ ] **Step 4: Run backend and MCP tests; format/lint/typecheck.**

- [ ] **Step 5: Commit only if asked.**

---

### Task 9: MCP snapshot and library tools

**Files:**
- Create: `mcp/packages/server/src/tools/SnapshotTools.ts`
- Create: `mcp/packages/server/src/tools/LibraryTools.ts`
- Modify: `mcp/packages/server/src/PenpotMcpServer.ts`
- Test: `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes existing RPC commands and their schemas: `get-file-snapshots {file-id}`, `create-file-snapshot {file-id, label?}`, `restore-file-snapshot {file-id, id}`, `update-file-snapshot {id, label}`, `delete-file-snapshot {id}`, `lock-file-snapshot {id}`, `unlock-file-snapshot {id}`; `get-file-libraries {file-id}`, `get-library-usage {file-id}`, `get-library-file-references {file-id}`, `link-file-to-library {file-id, library-id}`, `unlink-file-from-library {file-id, library-id}`, `get-team-shared-files {team-id}`, `get-team-recent-files {team-id}`.
- Produces tools:
  - Snapshots: `list_snapshots({fileId})`, `create_snapshot({fileId, label?})`, `restore_snapshot({fileId, snapshotId})`, `rename_snapshot({snapshotId, label})`, `delete_snapshot({snapshotId})`, `lock_snapshot({snapshotId})`, `unlock_snapshot({snapshotId})`.
  - Libraries/files: `list_file_libraries({fileId})`, `get_library_usage({fileId})`, `list_library_references({fileId})`, `connect_library({fileId, libraryId})`, `disconnect_library({fileId, libraryId})`, `list_team_shared_files({teamId})`, `list_recent_files({teamId})`.

- [ ] **Step 1: Write failing tests** in `BackendTools.http.test.ts`: add table cases asserting each tool's RPC path, Authorization Token header, kebab-case Transit keys, and response text parse.
- [ ] **Step 2: Run tests to verify failure.**
- [ ] **Step 3: Implement tool files, register in `PenpotMcpServer.initTools()`.**
- [ ] **Step 4: Run tests, typecheck, format.**
- [ ] **Step 5: Commit only if asked.**

---

### Task 10: MCP design-write tools for Phase 2 ops

**Files:**
- Modify: `mcp/packages/server/src/tools/DesignWriteTools.ts`
- Modify: `mcp/packages/server/data/initial_instructions.md`
- Modify: `mcp/README.md` (tool list / feature notes if any)
- Test: `mcp/packages/server/src/tools/BackendTools.http.test.ts`

**Interfaces:**
- Consumes Phase 2 backend ops and `DesignOpsTool` helper.
- Produces tools (each sends one op unless noted): `set_layout`, `remove_layout`, `set_child_layout`, `set_grid_cell`, `create_group`, `ungroup`, `clone_shape`, `create_shape_from_svg`, `create_component`, `instantiate_component`, `detach_component`, `delete_component`, `add_library_color`, `add_library_typography`, `add_token_set`, `add_token`, `add_token_theme`, `apply_token`, `add_image`, `set_image_fill`; extend the allowed-op set in `apply_design_ops` with all Phase 2 op names.
- Tool argument keys camelCase; nested attrs maps camelCase converted to kebab by the client (verify `toKebabCase` handles nested keys).

- [ ] **Step 1: Write failing tests**: extend tool-list assertion and add table cases for the new tools asserting path `mcp-apply-design-ops`, decoded op maps and kebab attrs; test `apply_design_ops` accepts each new op and rejects an unknown op before any request.
- [ ] **Step 2: Run tests to verify failure.**
- [ ] **Step 3: Implement tools; update `initial_instructions.md` server-side section with layout/component/token/media/snapshot flow and examples; mention text auto-size limitation.**
- [ ] **Step 4: Run tests, typecheck, format.**
- [ ] **Step 5: Commit only if asked.**

---

## Deferred to Phase 3

- Phase 3 plan: code generation tools, live-UI design capture, remaining web-action gaps, team/admin tools.
- Text auto-width/auto-height measurement (known spec gap).
