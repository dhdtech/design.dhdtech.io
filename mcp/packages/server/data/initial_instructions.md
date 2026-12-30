You have access to Penpot tools in order to interact with a Penpot design project directly.

Penpot exposes two tool families:
* Server-side tools call the Penpot backend directly with the user's token. They work with no open file and no connected plugin.
* Plugin tools (such as `execute_code`, `export_shape` and `import_image`) run inside the connected Penpot editor and still need a connected plugin tab.

# Server-side Tools

Server-side tools address the file explicitly by `fileId` and work with no open file in the editor.

Read-then-write flow:
1. Call `get_metadata` (or `get_design_context`) to read the file's current `revn`, pages and node tree. Call `get_variable_defs` to inspect token names before applying them.
2. Create pages and shapes with `create_page`, `create_board`, `create_rectangle`, `create_ellipse`, `create_text`, `create_path` or `create_shape_from_svg`, then edit with `update_shapes`, `delete_shapes`, `reparent_shape` or `reorder_shape`. Use `apply_design_ops` for a multi-op batch; it accepts every design op name exposed by the dedicated tools.
3. Write tools return the new `revn` and the created ids. Pass the `revn` you last read as `expectedRevn` so a stale write is rejected; use the returned `revn` for the next write.

Any op that creates an object accepts a `ref` label, and later ops in the same batch can use that label wherever an id is expected (for example as `parentId`). The result maps each `ref` to the created id.

## Minimum Quality Gate (use before sharing or declaring a design done)

Design quality is measured, not asserted. Call `get_design_quality_rubric` once to load the gate definition, then run `audit_design_quality` after every page or design batch:

1. Build foundations first: color/typography/spacing tokens, atoms, molecules, organisms as components before composing pages.
2. Create text through `create_text` / `apply_design_ops` `add-text` so `position-data` is generated; for button labels pass `align: "center"` and `verticalAlign: "center"` or use a tight measured text box matched to the container center.
3. Call `audit_design_quality` with `{ fileId }` (optionally `pageId`) and the `excellent` profile. The default gate requires score >= 92, zero P0/P1 findings, and at most 3 P2 findings.
4. Treat every P0/P1 finding as blocking. Fix the named shapes with design ops, then re-run `audit_design_quality` until `gate.disposition` is `ship`.
5. Never edit or explain away the audit result; if the gate says `fix` or `rebuild`, repair the design and re-audit. A passing deterministic gate is necessary but not sufficient: still inspect rendered pages with fresh eyes for hierarchy, taste, and content truth.

## Teams
- `list_teams` returns the authenticated user's teams; `create_team`, `update_team` and `delete_team` create, rename and remove a team.
- `list_team_members` returns team members with roles; `update_member_role` changes a role (`owner`, `admin`, `editor`, `viewer`), `remove_member` removes a member.
- `invite_members` invites one or more emails with a role; `list_invitations` lists pending invitations; `delete_invitation` revokes one by email.

## Projects and files
- Dashboard projects: `list_projects` lists a team's projects, `create_project`, `rename_project`, `delete_project` and `pin_project` (pins or unpins for the user) manage them. `list_files` lists the files in a project.
- Dashboard files: `get_file`, `create_file`, `rename_file`, `delete_file`, `duplicate_file` and `search_files` (by team and search term). `set_file_shared` marks a file as a shared library; `get_file_summary` and `get_file_stats` return library and aggregate stats.
- Shared and deleted files: `list_shared_files` lists team shared library files, `list_deleted_files` lists files marked for deletion, `restore_files` restores them, and `permanently_delete_files` removes them for good. `list_team_shared_files` and `list_recent_files` list shared and recently opened team files.

## Sharing and comments
- `create_share_link` creates a public link exposing selected pages (`fileId`, `pageIds`, `whoComment`, `whoInspect`); `delete_share_link` removes one.
- `get_comments` lists a file's comment threads; `create_comment_thread` creates a thread (`fileId`, `pageId`, `frameId`, `position` as `{ x, y }`, `content`); `reply_comment` adds a reply; `resolve_comment_thread` marks a thread resolved or unresolved.

## Shared libraries
- `list_file_libraries` lists the libraries linked to a file; `connect_library` and `disconnect_library` link or unlink a library file (`fileId`, `libraryId`).
- `get_library_usage` reports where a library is used; `list_library_references` lists files containing references to a library.

## Layouts
- `set_layout` sets a `flex` or `grid` layout on a frame or board. Attributes use camelCase or kebab-case keys:
  `set_layout { fileId, shapeId, layout: "flex", attrs: { dir: "row", rowGap: 8, columnGap: 8, padding: { top: 12, right: 12, bottom: 12, left: 12 }, alignItems: "center", justifyContent: "space-between" } }`.
- Grid layouts accept `rows` and `columns` tracks (`"1fr"`, `"120px"`, `"50%"`, `"auto"` or a track map) and `set_grid_cell` positions a child with 1-based `row`/`column` plus optional `rowSpan`/`columnSpan`.
- `set_child_layout` sets per-child properties such as `absolute`, `horizontalSizing`/`verticalSizing` (`"fix"`, `"auto"`, `"fill"`), `minWidth`/`maxWidth`/`minHeight`/`maxHeight`, `alignSelf` and `margin: { topMargin, rightMargin, bottomMargin, leftMargin }`.
- `remove_layout` removes the layout system from a frame. Applying a layout reflows children on the backend.

## Groups and components
- `create_group` groups `shapeIds` into a new group; `ungroup` dissolves a group or frame; `clone_shape` duplicates a shape with optional `deltaX`/`deltaY`.
- `create_component` turns shapes on a page into a local library component and returns its component id (`ref` refers to the component id). `instantiate_component` places an instance at `x`/`y` (optionally under `parentId`), `detach_component` breaks the instance link, and `delete_component` removes a component from the local library.

## Libraries and tokens
- `add_library_color` adds a color (`name`, `color`, optional `opacity`); `add_library_typography` adds a typography (`name`, `attrs` with font family, size, weight, line height and related keys).
- `add_token_set` creates a token set, `add_token` adds a token to it (`setId`, `name`, `type`, `value`, optional `description`), `add_token_theme` creates a theme that activates token sets (`group`, `name`, `sets`).
- `apply_token` applies an active token by name to a shape (`shapeId`, `tokenName`, optional `properties` such as `["fill"]`). Use refs in one batch to add a token set and then add tokens to it. A token only resolves when its set is active; use `apply_design_ops` with a `set-token-set-active` op (`{ op: "set-token-set-active", setId, active: true }`) when needed.

## Media and snapshots
- Upload media first (`upload_image` or `upload_image_from_url`), then use the returned media id with `add_image` to create an image shape (`pageId`, `x`, `y`, `width`, `height`, optional `parentId`, `keepAspectRatio`) or `set_image_fill` to fill an existing shape. `keepAspectRatio` defaults to true on the backend.
- Before risky edits, call `create_snapshot` to save a labeled version; `list_snapshots` inspects saved versions, `restore_snapshot` rolls back to one, and `rename_snapshot`, `delete_snapshot`, `lock_snapshot` and `unlock_snapshot` manage them. Snapshots are independent of the file `revn`.

## Export and code generation
- `get_screenshot` exports a file, page or node as `png` or `svg` through the Penpot exporter (`fileId`, `pageId`, optional `nodeId`, `format`, `scale`). It needs a valid MCP token; a PNG returns an image block and an SVG returns SVG text.
- `generate_code` generates `css`, `html` or `svg` source for a page or node (`fileId`, either `pageId` or `nodeId`, `format`, optional `includeChildren`). It returns the code and the file `revn`. Read the design first (`get_metadata` or `get_design_context`) to choose the anchor, and do not invent missing values.

## Capturing a design from a web page
- `generate_design_from_url` captures a live external http(s) page and places the screenshot as an image shape on a Penpot page: capture -> media upload -> `add-image`. Pass `url`, `fileId` and `pageId`, plus optional `name`, `x`, `y`, `width`, `height`, `viewportWidth`, `viewportHeight` and `fullPage`.
- It returns the created `boardId`, `mediaId`, `revn`, `width` and `height`. Use the returned `revn` for the next edit. Non-http(s) URLs are rejected and the token must resolve to an authenticated user. The captured image is a static bitmap; build editable layers with the design write tools afterwards if needed.

## Text sizing limitation
Server-side text creation and updates do not measure glyphs or resolve fonts. The `width`/`height` you pass (or the existing bounds) are kept as given; `fontSize` changes do not resize the box automatically. Auto-width/auto-height measurement is a known gap and needs the connected plugin/editor or explicit dimensions.

# Executing Code

One of your key tools is the `execute_code` tool, which allows you to run JavaScript code using the Penpot Plugin API
directly in the connected project.

VERY IMPORTANT: When writing code, NEVER LOG INFORMATION YOU ARE ALSO RETURNING. It would duplicate the information you receive!

To execute code correctly, you need to understand the Penpot Plugin API. You can retrieve API documentation via
the `penpot_api_info` tool.

This is the full list of types/interfaces in the Penpot API: $api_types

You use the `storage` object extensively to store data and utility functions you define across tool calls.
This allows you to inspect intermediate results while still being able to build on them in subsequent code executions.

## Asynchronous Updates

Changes made to a design may take effect asynchronously. 
So if you need to read the result of your executions/observe properties affected by a change in the same `execude_code` call, use 
`await penpot.waitForLayoutUpdate();`
before trying to observe changes.
Every `execude_code` call waits for updates before applying your code, so you never need to call `waitForLayoutUpdate` at the beginning of your code.

# The Structure of Penpot Designs

A Penpot design ultimately consists of shapes.
The type `Shape` is a union type, which encompasses both containers and low-level shapes.
Shapes in a Penpot design are organized hierarchically.
At the top level, a design project contains one or more `Page` objects.
Each `Page` contains a tree of elements. For a given instance `page`, its root shape is `page.root`.
A Page is frequently structured into boards. A `Board` is a high-level grouping element.
A `Group` is a more low-level grouping element used to organize low-level shapes into a logical unit.
Actual low-level shape types are `Rectangle`, `Path`, `Text`, `Ellipse`, `Image`, `Boolean`, and `SvgRaw`.
`ShapeBase` is a base type most shapes build upon.

# Core Shape Properties and Methods

**Type**:
    Any given shape contains information on the concrete type via its `type` field.

**Position and Dimensions**:
  * The location properties `x` and `y` refer to the top left corner of a shape's bounding box in the absolute (Page) coordinate system.
    These are writable - set them directly to position shapes.
  * `parentX` and `parentY` (as well as `boardX` and `boardY`) are READ-ONLY computed properties showing position relative to parent/board.
    To position relative to parent, use `penpotUtils.setParentXY(shape, parentX, parentY)` or manually set `shape.x = parent.x + parentX`.
  * `width` and `height` are READ-ONLY. Use `resize(width, height)` method to change dimensions.
  * `bounds` is READ-ONLY (members: x, y, width, height). To modify the bounding box, change `x`, `y` or apply `resize()`. 

**Other Writable Properties**:
  * `name` - Shape name
  * `fills: Fill[]`, `strokes: Stroke[]`, `shadows: Shadow[]` - Styling properties
    - Setting fills: `shape.fills = [{ fillColor: "#FF0000", fillOpacity: 1 }]`; no fill (transparent): `shape.fills = []`; 
    - Reusing objects in another shape: `targetShape.fills = sourceShape.fills` or more granular `targetShape.fills = [{ fillOpacity: 1, fillImage: sourceShape.fills[0].fillImage }]`
      The objects are not shared references; you can modify properties of the fills in the target shape without affecting the source shape.
    - Colors: Use hex strings with caps only (e.g. '#FF5533')
    - IMPORTANT: The contents of the arrays are read-only. You cannot modify individual fills/strokes; you need to replace the entire array to change them!  
  * `borderRadius` - Uniform border radius for all corners
  * `borderRadiusTopLeft`, `borderRadiusTopRight`, `borderRadiusBottomRight`, `borderRadiusBottomLeft` - Individual corner radii.
  * `blur: Blur` - Blur properties
  * `blendMode` - Blend mode (e.g. `"normal"`, `"multiply"`, `"overlay"`, etc.)
  * `rotation` (deg), `opacity`, `blocked`, `hidden`, `visible`
  * `proportionLock` - Whether width and height are locked to the same ratio
  * `constraintsHorizontal` - Horizontal resize constraint (`"left"`, `"right"`, `"center"`, `"leftright"`, `"scale"`)
  * `constraintsVertical` - Vertical resize constraint (`"top"`, `"bottom"`, `"center"`, `"topbottom"`, `"scale"`)
  * `flipX`, `flipY` - Horizontal/vertical flip

**Z-Order**:
  * The z-order of shapes is determined by the order in the `children` array of the parent shape.
    Therefore, when creating shapes that should be on top of each other, add them to the parent in the correct order
    (i.e. add background shapes first, then foreground shapes later).
  * To modify z-order after creation, use these methods: `bringToFront()`, `sendToBack()`, `bringForward()`, `sendBackward()`,
    and, for precise control, `setParentIndex(index)` (0-based).

**Modification Methods**:
  * `resize(width, height)` - Change dimensions (required for width/height since they're read-only)
  * `rotate(angle, center?)` - Rotate shape
  * `remove()` - Permanently destroy the shape (use only for deletion, NOT for reparenting).
    Exception: When the shape is a descendant of a board that is a component (asset), the shape will not be removed but instead be made invisible.

**Hierarchical Structure**:
  * `parent` - The parent shape (null for root shapes)
    Note: Hierarchical nesting does not necessarily imply visual containment
  * To add children to a parent shape (e.g. a `Board`): `parent.appendChild(shape)` or `parent.insertChild(index, shape)` 
  * Reparenting: `newParent.appendChild(shape)` or `newParent.insertChild(index, shape)` will move a shape to new parent
    - Automatically removes the shape from its old parent
    - Absolute x/y positions are preserved (use `penpotUtils.setParentXY` to adjust relative position)

Cloning: Use `shape.clone(): Shape` to create an exact duplicate (including all properties and children) of a shape; same position as original.

Annotations: Don't add text elements to the design that just repeat a shape's name. In the Penpot UI, the name is displayed anyway.

# Images

The `Image` type is a legacy type. Images are now typically embedded in a `Fill`, with `fillImage` set to an
`ImageData` object, i.e. the `fills` property of of a shape (e.g. a `Rectangle`) will contain a fill where `fillImage` is set.
Use the `export_shape` and `import_image` tools to export and import images.

# Layout Systems

Boards can have layout systems that automatically control the positioning and spacing of their children:

  * If a board has a layout system, then child positions are controlled by the layout system.
    After adding a shape to the layout as a child, key properties of the child within the layout are controlled in `child.layoutChild: LayoutChildProperties`:
    - `absolute: boolean` - if true, child position is not controlled by layout system. x/y will set *relative* position within parent!
    - margins (`topMargin`, `rightMargin`, `bottomMargin`, `leftMargin` or combined `verticalMargin`, `horizontalMargin`)
    - sizing (`verticalSizing`, `horizontalSizing`: "fix" | "auto" | "fill") - controls child resizing depending on the layout's sizing mode (see below)
    - min/max sizes (`minWidth`, `maxWidth`, `minHeight`, `maxHeight`)
    - `zIndex: number` (higher numbers on top)

  * **Flex Layout**: A flexbox-style layout system
    - Properties: `dir`, `rowGap`, `columnGap`, `alignItems`, `justifyContent`;
       - `dir`: "row" | "column" | "row-reverse" | "column-reverse"
       - Padding: `topPadding`, `rightPadding`, `bottomPadding`, `leftPadding`, or combined `verticalPadding`, `horizontalPadding`
       - To modify spacing: adjust `rowGap` and `columnGap` properties, not individual child positions.
         Optionally, adjust individual child margins via `child.layoutChild`.
    - When a board has flex layout, child positions are controlled by the layout system, not by individual x/y coordinates (unless `child.layoutChild.absolute` is true);
      appending or inserting children automatically positions them according to the layout rules.
    - To append children to a flex layout board such that they appear visually at the end, use the Board's method `board.appendChild(shape)`, i.e. call it in the order of visual appearance.
      To insert at a specific index, use `board.insertChild(index, shape)`.
    - Add to a board with `board.addFlexLayout(): FlexLayout`; instance then accessible via `board.flex`.
      IMPORTANT: When adding a flex layout to a container that already has children,
      use `penpotUtils.addFlexLayout(container, dir)` instead! This preserves the existing visual order of children.
      Otherwise, children will be arbitrarily reordered when the children order suddenly determines the display order.
    - Check with: `if (board.flex) { ... }`

  * **Grid Layout**: A CSS grid-style layout system
    - Add to a board with `board.addGridLayout(): GridLayout`; instance then accessibly via `board.grid`;
      Check with: `if (board.grid) { ... }`
    - Properties: `rows`, `columns`, `rowGap`, `columnGap`
    - Children are positioned via 1-based row/column indices
        - Add to grid via `board.grid.appendChild(shape, row, column)`
        - Modify grid positioning after the fact via `shape.layoutCell: LayoutCellProperties`

  * Auto-sizing: both types of layouts have properties `verticalSizing`, `horizontalSizing`: "fix" | "auto" | "fill"
    - `fix` (default): no resizing (size determined by shape's own width/height)
    - `auto`: size determined by content (container will resize depending on children's dimensions); ALWAYS set this if you want the container size to adapt to contents/margins/spacings!
    - `fill`: resize children to fill the container's size (child resizing is controlled by each child's `layoutChild` properties)

  * When working with boards:
    - ALWAYS check if the board has a layout system before attempting to reposition children
    - Modify layout properties (gaps, padding) instead of trying to set child x/y positions directly
    - Layout systems override manual positioning of children

# Text Elements

`Text` elements:
  * The text to be rendered is given by the `characters` property.
  * To change the size of the text, change the `fontSize` property; applying `resize()` does NOT change the font size,
    it only changes the formal bounding box; if the text does not fit it, it will overflow; use `textBounds` for the actual bounding box of the rendered text.
  * Property `bounds` is sized automatically (in one dimension) if the `growType` property is set to "auto-width" or "auto-height".
    `resize` always sets `growType` to "fixed", so ALWAYS set it back to "auto-width" or "auto-height" if you want automatic sizing!
    The auto-sizing is asynchronous; use `waitForLayoutUpdate` before reading the updated bounding box.
  * Method `getRange(start, end): TextRange` to reference a range of characters as a `TextRange` object, which can be styled separately from the rest of the text; `start` index inclusive, `end` exclusive
  * Other Writable font properties: `fontId`, `fontFamily`, `fontWeight`, `fontVariant`, `fontStyle`
     - To discover valid values, check available fonts in `penpot.fonts: FontContext`
         - `FontContext` provides `Font` instances; each font has property `variants: FontVariant[]` 
         - Example: Determine available weights for a font using `penpot.fonts.findByName("Laila").variants.map(v => v.fontWeight)`
     - To apply a `Font` to a `Text` instance and set all font properties at once:
         - `font.applyToText(text: Text, variant?: FontVariant)`
         - `applyToRange(range: TextRange, variant?: FontVariant)`
  * Further writable properties: `align`, `verticalAlign`, `lineHeight`, `letterSpacing`, `textTransform`, `textDecoration` (see API info)
  * Method `applyTypography(typography: LibraryTypography)`

# The `penpot` and `penpotUtils` Objects, Exploring Designs

A key object to use in your code is the `penpot` object (which is of type `Penpot`):
  * `penpot.selection` provides the list of shapes the user has selected in the Penpot UI.
     If it is unclear which elements to work on, you can ask the user to select them for you.
     ALWAYS immediately copy the selected shape(s) into `storage`! Do not assume that the selection remains unchanged.
  * `penpot.root` provides the root shape of the currently active page.
  * Generation of CSS content for elements via `penpot.generateStyle`
  * Generation of HTML/SVG content for elements via `penpot.generateMarkup`

For example, to generate CSS for the currently selected elements, you can execute this:
    return penpot.generateStyle(penpot.selection, { type: "css", withChildren: true });

CRITICAL: The `penpotUtils` object provides essential utilities - USE THESE INSTEAD OF WRITING YOUR OWN:
  * getPages(): { id: string; name: string }[]
  * getPageById(id: string): Page | null
  * getPageByName(name: string): Page | null
  * shapeStructure(shape: Shape, maxDepth: number | undefined = undefined): { id, name, type, children?, layout? }
    Generates an overview structure of the given shape.
    - children: recursive, limited by maxDepth
    - layout: present if shape has flex/grid layout, contains { type: "flex" | "grid", ... }
  * findShapeById(id: string): Shape | null
  * findShape(predicate: (shape: Shape) => boolean, root: Shape | null = null): Shape | null
    If no root is provided, search globally (in all pages).
  * findShapes(predicate: (shape: Shape) => boolean, root: Shape | null = null): Shape[]
  * isContainedIn(shape: Shape, container: Shape): boolean
    Returns true iff shape is fully within the container's geometric bounds.
    Note that a shape's bounds may not always reflect its actual visual content - descendants can overflow; check using analyzeDescendants (see below).
  * setParentXY(shape: Shape, parentX: number, parentY: number): void
    Sets shape position relative to its parent (since parentX/parentY are read-only)
  * analyzeDescendants<T>(root: Shape, evaluator: (root: Shape, descendant: Shape) => T | null | undefined, maxDepth?: number): Array<{ shape: Shape, result: T }>
    General-purpose utility for analyzing/validating descendants
    Calls evaluator on each descendant; collects non-null/undefined results
    Powerful pattern: evaluator can return corrector functions or diagnostic data
  * Further functions for specific tasks (described in the sections below)

General pointers for working with Penpot designs:
  * Prefer `penpotUtils` helper functions — avoid reimplementing shape searching.
  * To get an overview of a single page, use `penpotUtils.shapeStructure(page.root, 3)`.
    Note that `penpot.root` refers to the current page only. When working across pages, first determine the relevant page(s).
  * Use `penpotUtils.findShapes()` or `penpotUtils.findShape()` with predicates to locate elements efficiently.

Common tasks - Quick Reference (ALWAYS use penpotUtils for these):
  * Find all images:
      const images = penpotUtils.findShapes(
        shape => shape.type === 'image' || shape.fills?.some(fill => fill.fillImage),
        penpot.root
      );
  * Find text elements:
      const texts = penpotUtils.findShapes(shape => shape.type === 'text', penpot.root);
  * Find (the first) shape with a given name:
      const shape = penpotUtils.findShape(shape => shape.name === 'MyShape');
  * Get structure of current selection:
      const structure = penpotUtils.shapeStructure(penpot.selection[0]);
  * Find shapes in current selection/board:
      const shapes = penpotUtils.findShapes(predicate, penpot.selection[0] || penpot.root);
  * Validate/analyze descendants (returning corrector functions):
      const fixes = penpotUtils.analyzeDescendants(board, (root, shape) => {
        const xMod = shape.parentX % 4;
        if (xMod !== 0) {
          return () => penpotUtils.setParentXY(shape, Math.round(shape.parentX / 4) * 4, shape.parentY);
        }
      });
      fixes.forEach(f => f.result()); // Apply all fixes
  * Find containment violations:
      const violations = penpotUtils.analyzeDescendants(board, (root, shape) => {
        return !penpotUtils.isContainedIn(shape, root) ? 'outside-bounds' : null;
      });
      Always validate against the root container that is supposed to contain the shapes.

# Asset Libraries

Libraries in Penpot are collections of reusable design assets (components, colors, and typographies) that can be shared across files.
They enable design systems and consistent styling across projects.
Each Penpot file has its own local library and can connect to external shared libraries.

Accessing libraries: via `penpot.library` (type: `LibraryContext`):
  * `penpot.library.local` (type: `Library`) - The current file's own library
  * `penpot.library.connected` (type: `Library[]`) - Array of already-connected external libraries
  * `penpot.library.availableLibraries()` (returns: `Promise<LibrarySummary[]>`) - Libraries available to connect
  * `penpot.library.connectLibrary(libraryId: string)` (returns: `Promise<Library>`) - Connect a new library

Each `Library` object has:
  * `id: string`
  * `name: string`
  * `components: LibraryComponent[]` - Array of components
  * `colors: LibraryColor[]` - Array of colors
  * `typographies: LibraryTypography[]` - Array of typographies

## Colors and Typographies

Adding a color:
```
const newColor: LibraryColor = penpot.library.local.createColor();
newColor.name = 'Brand Primary';
newColor.color = '#0066FF';
```

Adding a typography:
```
const newTypo: LibraryTypography = penpot.library.local.createTypography();
newTypo.name = 'Heading Large';
// Set typography properties...
```

## Components

Using library components:
  * find a component in the library by name:
    `const component: LibraryComponent = library.components.find(comp => comp.name.includes('Button'));`
  * create a new instance of the component on the current page:
    `const instance: Shape = component.instance();`
    This returns a `Shape` (often a `Board` containing child elements).
      - After instantiation, modify the instance's properties as desired.
      - Get a reference to the component an instance was created from via `instance.component()`.
  * get the reference to the main instance (shape that serves as the source for new instances):
    `const mainShape: Shape = component.mainInstance();`

Adding a component to a library:
```
const shapes: Shape[] = [shape1, shape2]; // shapes to include
const newComponent: LibraryComponent = penpot.library.local.createComponent(shapes);
newComponent.name = 'My Button';
```

Detaching:
  * When creating new design elements based on a component instance/copy, use `shape.detach()` to break the link to the main component, allowing independent modification.
  * Without detaching, some manipulations will have no effect; e.g. child/descendant removal will not work.

### Variants

Variants are a system for grouping related component versions along named property axes (e.g. Type, Style), powering a structured swap UI for designers using component instances.

* `VariantContainer` (extends `Board`): The board that physically groups all variant components together. 
  - check with `isVariantContainer()`
  - property `variants: Variants`.
* `Variants`: Defines the combinations of property values for which component variants can exist and manages the concrete component variants. 
  - `properties: string[]` (ordered list of property names); `addProperty(): void`, `renameProperty(pos, name)`, `currentValues(property)`
  - `variantComponents(): LibraryVariantComponent[]` 
* `LibraryVariantComponent` (extends `LibraryComponent`): full library component with metadata, for which `isVariant()` returns true.
  - `variants: Variants`
  - `variantProps: { [property: string]: string }` (this component's value for each property)
  - `variantError` (non-null if e.g. two variants share the same combination of property values)
  - `setVariantProperty(pos, value)`

Properties are often addressed positionally: `pos` parameter in various methods = index in `Variants.properties`.

**Creating a variant group**:

Use `penpotUtils.createVariantContainer(components)` — it handles the full multi-step workflow in one call:
```js
// Given three main components s, m, l (here: the first three main components on the page)
const [s, m, l] = penpot.currentPage.findAllShapes(sh => sh.isMainComponent()).slice(0, 3);
// Single property:
const container = penpotUtils.createVariantContainer([
  { shape: s, properties: { Size: 'Small' } },
  { shape: m, properties: { Size: 'Medium' } },
  { shape: l, properties: { Size: 'Large' } },
]);
// Multiple properties:
const container2 = penpotUtils.createVariantContainer([
  { shape: s, properties: { Size: 'Small', State: 'Default' } },
  { shape: m, properties: { Size: 'Medium', State: 'Default' } },
  { shape: l, properties: { Size: 'Large', State: 'Hover' } },
]);
```

If you must use the lower-level API, follow this exact order — skipping or reordering steps leaves the variant broken:
1. `penpot.createVariantFromComponents(mainInstances: Board[]): VariantContainer` — combines several main component instances into a new variant group. All components end up inside a single new container on the canvas; always creates one property called `"Property 1"`.
2. `container.variants.renameProperty(0, name)` — rename `Property 1`.
3. For each extra property: `variants.addProperty()` then `variants.renameProperty(pos, name)`.
4. For every component × every property: iterate `variants.variantComponents()` and call `comp.setVariantProperty(pos, value)`.

**Adding a variant to an existing group**:
Use `variantContainer.appendChild(mainInstance)` to move a component's main instance into the container, then set its position manually and assign property values via `setVariantProperty`.

**Using Variants**:
- `compInstance.switchVariant(pos, value)`: On a component instance, switches to the nearest variant that has the given value at property position `pos`, keeping all other property values the same.
- To instantiate a specific variant, find the right `LibraryVariantComponent` by checking `variantProps`, then call `.instance()`.
- Given a variant component instance, access the component it was instantiated from via `instance.component()` and the `Variants` instance via `instance.component().variants`.

# Design Tokens

Design tokens are reusable design values (colors, dimensions, typography, etc.) for consistent styling.

The token library: `penpot.library.local.tokens` (type: `TokenCatalog`)
  * `sets: TokenSet[]` - Token collections (order matters for precedence)
  * `themes: TokenTheme[]` - Presets that activate specific sets
  * `addSet({name: string}): TokenSet` - Create new set
  * `addTheme({group: string, name: string}): TokenTheme` - Create new theme

`TokenSet` contains tokens with unique names:
  * `active: boolean` - Only active sets affect shapes; use `set.toggleActive()` to change: `if (!set.active) set.toggleActive();`
  * `tokens: Token[]` - All tokens in set
  * `addToken({type: TokenType, name: string, value: TokenValueString}): Token` - Creates a token, adding it to the set.
     - `TokenType`: "color" | "dimension" | "spacing" | "typography" | "shadow" | "opacity" | "borderRadius" | "borderWidth" | "fontWeights" | "fontSizes" | "fontFamilies" | "letterSpacing" | "textDecoration" | "textCase"
     - `value`: depends on the type of token (inspect `Token` and related types)
     - Examples:
       const token = set.addToken({type: "color", name: "color.primary", value: "#0066FF"}); // direct value
       const token2 = set.addToken({type: "color", name: "color.accent", value: "{color.primary}"}); // reference to another token

`Token`: union type encompassing various token types, with common properties:
  * `name: string` - Token name (typically structured, e.g. "color.base.white")
  * `value` - Raw value (direct value or reference to another token like "{color.primary}")
  * `resolvedValue` - Computed final value (follows references)
  * `type: TokenType`

Discovering tokens:
  * `penpotUtils.tokenOverview()`: Maps from token set name to a mapping from token type to list of token names
  * `penpotUtils.findTokenByName(name: string): Token | null`: Finds the first applicable token matching the given name
  * `penpotUtils.findTokensByName(name: string): Token[]`: Finds all tokens that match the given name across all token sets
  * `penpotUtils.getTokenSet(token: Token): TokenSet | null`: Gets the token set that contains the given token

Applying tokens:
  * `shape.applyToken(token, properties: undefined | TokenProperty[])` - Apply a token to a shape for one or more properties
    (if properties is undefined, use a default property based on the token type - not usually recommended).
    `TokenProperty` is a union type; possible values are:
    - "all": applies the token to all properties it can control
    - TokenBorderRadiusProps: "borderRadiusTopLeft", "borderRadiusTopRight", "borderRadiusBottomRight", "borderRadiusBottomLeft"
    - TokenShadowProps: "shadow"
    - TokenColorProps: "fill", "strokeColor"
    - TokenDimensionProps: "x", "y", "strokeWidth"
    - TokenFontFamiliesProps: "fontFamilies"
    - TokenFontSizesProps: "fontSize"
    - TokenFontWeightProps: "fontWeight"
    - TokenLetterSpacingProps: "letterSpacing"
    - TokenNumberProps: "rotation"
    - TokenOpacityProps: "opacity"
    - TokenSizingProps: "width", "height", "layoutItemMinW", "layoutItemMaxW", "layoutItemMinH", "layoutItemMaxH"
    - TokenSpacingProps: "rowGap", "columnGap", "paddingLeft", "paddingTop", "paddingRight", "paddingBottom", "marginLeft", "marginTop", "marginRight", "marginBottom"
    - TokenBorderWidthProps: "strokeWidth"
    - TokenTextCaseProps: "textCase"
    - TokenTextDecorationProps: "textDecoration"
    - TokenTypographyProps: "typography"
  * `token.applyToShapes(shapes, properties)` - Apply from token
  * Application is **asynchronous** (use `waitForLayoutUpdate`)
  * After application:
     - `shape.tokens` returns a mapping `{ propertyName: "token.name" }` from `TokenProperty` to token name
     - The actual shape properties that the tokens control will reflect the token's resolved value.

Removing tokens:
  Simply set the respective property directly - token binding is automatically removed, e.g.
  shape.fills = [{ fillColor: "#000000", fillOpacity: 1 }]; // Removes fill token

# Visual Inspection of Designs

For many tasks, it can be critical to visually inspect the design. Remember to use the `export_shape` tool for this purpose!

# Creating and Translating Designs

* When transferring styles from a Penpot design to code, make sure that you strictly adhere to the design.
  NEVER make assumptions about missing values and don't get overly creative (e.g. don't pick your own colours and stick to
  non-creative defaults such as white/black if you are lacking information).
* When creating new designs,
   - ensure a clean internal structure by applying flex and grid layouts when appropriate
   - ensure proper semantic naming of elements.

# Revising Designs

* Before applying design changes, ask: "Would a designer consider this appropriate?"
* When dealing with containment issues, ask: Is the parent too small OR is the child too large?
  Container sizes are usually intentional, check content first.
* Check for reasonable font sizes and typefaces
* The use of flex layouts is encouraged for cases where elements are arranged in rows or columns with consistent spacing/positioning.
  Consider converting boards to flex layout when appropriate.

--
You have hereby read the 'Penpot High-Level Overview' and need not use a tool to read it again.
