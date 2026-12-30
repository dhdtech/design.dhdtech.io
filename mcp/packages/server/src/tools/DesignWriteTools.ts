import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Optional expected file revision used to reject stale writes.
 */
const EXPECTED_REVN_SCHEMA = z
    .number()
    .int()
    .min(0)
    .optional()
    .describe("Optional file revision the caller expects; the backend rejects the write when the stored revn differs.");

/**
 * Optional ref label for referencing a created object later in the same batch.
 */
const REF_SCHEMA = z
    .string()
    .min(1)
    .max(250)
    .optional()
    .describe("Optional ref label used to reference the created object later in the same batch.");

/**
 * Optional parent shape identifier.
 */
const PARENT_ID_SCHEMA = z.string().min(1).optional().describe("Optional identifier of the parent shape.");

/**
 * Optional shape fills passed through to the backend.
 */
const FILLS_SCHEMA = z
    .array(z.record(z.string(), z.unknown()))
    .optional()
    .describe("Optional fills of the shape, using Penpot fill properties such as fillColor and fillOpacity.");

/**
 * Allowed design op names for the generic apply_design_ops tool.
 */
const ALLOWED_DESIGN_OPS = [
    "add-page",
    "rename-page",
    "delete-page",
    "reorder-page",
    "add-board",
    "add-rectangle",
    "add-ellipse",
    "add-text",
    "add-path",
    "add-svg",
    "add-image",
    "set-image-fill",
    "update-shape",
    "delete-shape",
    "reparent-shape",
    "reorder-shape",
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
    "regenerate-text-position-data",
    "reparent-page-shapes",
] as const;

const ALLOWED_DESIGN_OP_SET: ReadonlySet<string> = new Set(ALLOWED_DESIGN_OPS);

/**
 * Base class for tools that apply design ops through mcp-apply-design-ops.
 */
abstract class DesignOpsTool<TArgs extends object> extends PenpotApiTool<TArgs> {
    protected constructor(mcpServer: PenpotMcpServer, inputSchema: z.ZodRawShape) {
        super(mcpServer, inputSchema);
    }

    /**
     * Applies a batch of design ops and returns the backend result as JSON.
     *
     * @param fileId - Identifier of the file to update
     * @param ops - Design ops to apply
     * @param expectedRevn - Optional expected file revision
     */
    protected async applyOps(
        fileId: string,
        ops: Record<string, unknown>[],
        expectedRevn?: number
    ): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("mcp-apply-design-ops", {
            fileId,
            ops,
            expectedRevn,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Arguments class for CreatePageTool.
 */
export class CreatePageArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        name: z.string().min(1).describe("Name of the new page."),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    name!: string;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for RenamePageTool.
 */
export class RenamePageArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        pageId: z.string().min(1).describe("Identifier of the page to rename."),
        name: z.string().min(1).describe("New name of the page."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    name!: string;
    expectedRevn?: number;
}

/**
 * Arguments class for DeletePageTool.
 */
export class DeletePageArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        pageId: z.string().min(1).describe("Identifier of the page to delete."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    expectedRevn?: number;
}

/**
 * Arguments class for ReorderPageTool.
 */
export class ReorderPageArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        pageId: z.string().min(1).describe("Identifier of the page to reorder."),
        index: z.number().int().min(0).describe("New zero-based position of the page."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    index!: number;
    expectedRevn?: number;
}

/**
 * Arguments class for shape creation tools.
 */
export class CreateShapeArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        pageId: z.string().min(1).describe("Identifier of the page that will contain the new shape."),
        x: z.number().describe("Left position of the shape."),
        y: z.number().describe("Top position of the shape."),
        width: z.number().describe("Width of the shape."),
        height: z.number().describe("Height of the shape."),
        name: z.string().min(1).optional().describe("Optional name of the new shape."),
        parentId: PARENT_ID_SCHEMA,
        fills: FILLS_SCHEMA,
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    x!: number;
    y!: number;
    width!: number;
    height!: number;
    name?: string;
    parentId?: string;
    fills?: Record<string, unknown>[];
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for CreateTextTool.
 */
export class CreateTextArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        pageId: z.string().min(1).describe("Identifier of the page that will contain the new text."),
        x: z.number().describe("Left position of the text."),
        y: z.number().describe("Top position of the text."),
        width: z.number().describe("Width of the text."),
        height: z.number().describe("Height of the text."),
        text: z.string().describe("Text content of the new text shape."),
        fontSize: z.union([z.number(), z.string()]).optional().describe("Optional font size of the text."),
        fontFamily: z.string().optional().describe("Optional font family name of the text."),
        fontWeight: z.union([z.number(), z.string()]).optional().describe("Optional font weight of the text."),
        align: z.enum(["left", "center", "right", "justify"]).optional().describe("Optional horizontal alignment of the text."),
        verticalAlign: z.enum(["top", "center", "bottom"]).optional().describe("Optional vertical alignment of the text inside its box."),
        lineHeight: z.union([z.number(), z.string()]).optional().describe("Optional line height multiplier of the text."),
        letterSpacing: z.union([z.number(), z.string()]).optional().describe("Optional letter spacing of the text."),
        textTransform: z.enum(["none", "uppercase", "lowercase", "capitalize"]).optional().describe("Optional text transform."),
        textDecoration: z.enum(["none", "underline", "line-through"]).optional().describe("Optional text decoration."),
        fills: FILLS_SCHEMA,
        parentId: PARENT_ID_SCHEMA,
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    x!: number;
    y!: number;
    width!: number;
    height!: number;
    text!: string;
    fontSize?: number | string;
    fontFamily?: string;
    fontWeight?: number | string;
    align?: "left" | "center" | "right" | "justify";
    verticalAlign?: "top" | "center" | "bottom";
    lineHeight?: number | string;
    letterSpacing?: number | string;
    textTransform?: "none" | "uppercase" | "lowercase" | "capitalize";
    textDecoration?: "none" | "underline" | "line-through";
    fills?: Record<string, unknown>[];
    parentId?: string;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for CreatePathTool.
 */
export class CreatePathArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        pageId: z.string().min(1).describe("Identifier of the page that will contain the new path."),
        x: z.number().describe("Left position of the path."),
        y: z.number().describe("Top position of the path."),
        width: z.number().describe("Width of the path."),
        height: z.number().describe("Height of the path."),
        content: z
            .array(z.record(z.string(), z.unknown()))
            .optional()
            .describe("Optional path segments; defaults to a diagonal line across the bounds."),
        parentId: PARENT_ID_SCHEMA,
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    x!: number;
    y!: number;
    width!: number;
    height!: number;
    content?: Record<string, unknown>[];
    parentId?: string;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for UpdateShapesTool.
 */
export class UpdateShapesArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        pageId: z
            .string()
            .min(1)
            .optional()
            .describe(
                "Optional page identifier applied to every op that does not specify its own pageId; " +
                    "when omitted the backend locates each shape's page."
            ),
        ops: z
            .array(
                z.object({
                    shapeId: z.string().min(1).describe("Identifier of the shape to update."),
                    pageId: z
                        .string()
                        .min(1)
                        .optional()
                        .describe("Optional page identifier for this shape; overrides the top-level pageId."),
                    attrs: z
                        .record(z.string(), z.unknown())
                        .describe("Shape attributes to update, with camelCase or kebab-case keys."),
                })
            )
            .min(1)
            .describe("Shapes to update in one atomic batch."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId?: string;
    ops!: { shapeId: string; pageId?: string; attrs: Record<string, unknown> }[];
    expectedRevn?: number;
}

/**
 * Arguments class for DeleteShapesTool.
 */
export class DeleteShapesArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        pageId: z.string().min(1).describe("Identifier of the page that contains the shapes."),
        shapeIds: z.array(z.string().min(1)).min(1).describe("Identifiers of the shapes to delete."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    shapeIds!: string[];
    expectedRevn?: number;
}

/**
 * Arguments class for ReparentShapeTool.
 */
export class ReparentShapeArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        pageId: z.string().min(1).describe("Identifier of the page that contains the shape."),
        shapeId: z.string().min(1).describe("Identifier of the shape to move."),
        parentId: z.string().min(1).describe("Identifier of the new parent shape."),
        index: z.number().int().min(0).optional().describe("Optional zero-based position under the new parent."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    shapeId!: string;
    parentId!: string;
    index?: number;
    expectedRevn?: number;
}

/**
 * Arguments class for ReorderShapeTool.
 */
export class ReorderShapeArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        pageId: z.string().min(1).describe("Identifier of the page that contains the shape."),
        shapeId: z.string().min(1).describe("Identifier of the shape to reorder."),
        index: z.number().int().min(0).describe("New zero-based position of the shape under its parent."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    shapeId!: string;
    index!: number;
    expectedRevn?: number;
}

/**
 * Arguments class for ApplyDesignOpsTool.
 */
export class ApplyDesignOpsArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to update."),
        ops: z
            .array(z.record(z.string(), z.unknown()))
            .min(1)
            .describe("Design ops to apply as one atomic batch; each op name must be in the allowed set."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    ops!: Record<string, unknown>[];
    expectedRevn?: number;
}

/**
 * Tool for creating a page.
 */
export class CreatePageTool extends DesignOpsTool<CreatePageArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreatePageArgs.schema);
    }

    public getToolName(): string {
        return "create_page";
    }

    public getToolDescription(): string {
        return "Creates a new page in a Penpot file.";
    }

    protected async executeCore(args: CreatePageArgs): Promise<ToolResponse> {
        return this.applyOps(args.fileId, [{ op: "add-page", name: args.name, ref: args.ref }], args.expectedRevn);
    }
}

/**
 * Tool for renaming a page.
 */
export class RenamePageTool extends DesignOpsTool<RenamePageArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, RenamePageArgs.schema);
    }

    public getToolName(): string {
        return "rename_page";
    }

    public getToolDescription(): string {
        return "Renames a page in a Penpot file.";
    }

    protected async executeCore(args: RenamePageArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [{ op: "rename-page", pageId: args.pageId, name: args.name }],
            args.expectedRevn
        );
    }
}

/**
 * Tool for deleting a page.
 */
export class DeletePageTool extends DesignOpsTool<DeletePageArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DeletePageArgs.schema);
    }

    public getToolName(): string {
        return "delete_page";
    }

    public getToolDescription(): string {
        return "Deletes a page from a Penpot file.";
    }

    protected async executeCore(args: DeletePageArgs): Promise<ToolResponse> {
        return this.applyOps(args.fileId, [{ op: "delete-page", pageId: args.pageId }], args.expectedRevn);
    }
}

/**
 * Tool for reordering a page.
 */
export class ReorderPageTool extends DesignOpsTool<ReorderPageArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ReorderPageArgs.schema);
    }

    public getToolName(): string {
        return "reorder_page";
    }

    public getToolDescription(): string {
        return "Moves a page to a new position in a Penpot file.";
    }

    protected async executeCore(args: ReorderPageArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [{ op: "reorder-page", pageId: args.pageId, index: args.index }],
            args.expectedRevn
        );
    }
}

/**
 * Base class for tools that create a single shape on a page.
 */
abstract class CreateShapeTool extends DesignOpsTool<CreateShapeArgs> {
    protected constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateShapeArgs.schema);
    }

    protected abstract getOpName(): string;

    protected async executeCore(args: CreateShapeArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: this.getOpName(),
                    pageId: args.pageId,
                    x: args.x,
                    y: args.y,
                    width: args.width,
                    height: args.height,
                    name: args.name,
                    parentId: args.parentId,
                    fills: args.fills,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for creating a board (frame).
 */
export class CreateBoardTool extends CreateShapeTool {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer);
    }

    public getToolName(): string {
        return "create_board";
    }

    public getToolDescription(): string {
        return "Creates a board (frame) on a page of a Penpot file.";
    }

    protected getOpName(): string {
        return "add-board";
    }
}

/**
 * Tool for creating a rectangle.
 */
export class CreateRectangleTool extends CreateShapeTool {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer);
    }

    public getToolName(): string {
        return "create_rectangle";
    }

    public getToolDescription(): string {
        return "Creates a rectangle on a page of a Penpot file.";
    }

    protected getOpName(): string {
        return "add-rectangle";
    }
}

/**
 * Tool for creating an ellipse.
 */
export class CreateEllipseTool extends CreateShapeTool {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer);
    }

    public getToolName(): string {
        return "create_ellipse";
    }

    public getToolDescription(): string {
        return "Creates an ellipse on a page of a Penpot file.";
    }

    protected getOpName(): string {
        return "add-ellipse";
    }
}

/**
 * Tool for creating a text shape.
 */
export class CreateTextTool extends DesignOpsTool<CreateTextArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateTextArgs.schema);
    }

    public getToolName(): string {
        return "create_text";
    }

    public getToolDescription(): string {
        return "Creates a text shape on a page of a Penpot file.";
    }

    protected async executeCore(args: CreateTextArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "add-text",
                    pageId: args.pageId,
                    x: args.x,
                    y: args.y,
                    width: args.width,
                    height: args.height,
                    text: args.text,
                    fontSize: args.fontSize,
                    fontFamily: args.fontFamily,
                    fontWeight: args.fontWeight,
                    align: args.align,
                    verticalAlign: args.verticalAlign,
                    lineHeight: args.lineHeight,
                    letterSpacing: args.letterSpacing,
                    textTransform: args.textTransform,
                    textDecoration: args.textDecoration,
                    fills: args.fills,
                    parentId: args.parentId,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for creating a path shape.
 */
export class CreatePathTool extends DesignOpsTool<CreatePathArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreatePathArgs.schema);
    }

    public getToolName(): string {
        return "create_path";
    }

    public getToolDescription(): string {
        return "Creates a path shape on a page of a Penpot file.";
    }

    protected async executeCore(args: CreatePathArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "add-path",
                    pageId: args.pageId,
                    x: args.x,
                    y: args.y,
                    width: args.width,
                    height: args.height,
                    content: args.content,
                    parentId: args.parentId,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for updating one or more shapes in one batch.
 */
export class UpdateShapesTool extends DesignOpsTool<UpdateShapesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, UpdateShapesArgs.schema);
    }

    public getToolName(): string {
        return "update_shapes";
    }

    public getToolDescription(): string {
        return "Updates attributes of one or more shapes in one atomic batch.";
    }

    protected async executeCore(args: UpdateShapesArgs): Promise<ToolResponse> {
        const ops = args.ops.map((entry) => ({
            op: "update-shape",
            pageId: entry.pageId ?? args.pageId,
            shapeId: entry.shapeId,
            attrs: mapKeysToKebab(entry.attrs),
        }));
        return this.applyOps(args.fileId, ops, args.expectedRevn);
    }
}

/**
 * Tool for deleting one or more shapes in one batch.
 */
export class DeleteShapesTool extends DesignOpsTool<DeleteShapesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DeleteShapesArgs.schema);
    }

    public getToolName(): string {
        return "delete_shapes";
    }

    public getToolDescription(): string {
        return "Deletes one or more shapes from a page in one atomic batch.";
    }

    protected async executeCore(args: DeleteShapesArgs): Promise<ToolResponse> {
        const ops = args.shapeIds.map((shapeId) => ({
            op: "delete-shape",
            pageId: args.pageId,
            shapeId,
        }));
        return this.applyOps(args.fileId, ops, args.expectedRevn);
    }
}

/**
 * Tool for moving a shape under a new parent.
 */
export class ReparentShapeTool extends DesignOpsTool<ReparentShapeArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ReparentShapeArgs.schema);
    }

    public getToolName(): string {
        return "reparent_shape";
    }

    public getToolDescription(): string {
        return "Moves a shape under a new parent shape.";
    }

    protected async executeCore(args: ReparentShapeArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "reparent-shape",
                    pageId: args.pageId,
                    shapeId: args.shapeId,
                    parentId: args.parentId,
                    index: args.index,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for reordering a shape under its parent.
 */
export class ReorderShapeTool extends DesignOpsTool<ReorderShapeArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ReorderShapeArgs.schema);
    }

    public getToolName(): string {
        return "reorder_shape";
    }

    public getToolDescription(): string {
        return "Moves a shape to a new position under its parent.";
    }

    protected async executeCore(args: ReorderShapeArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [{ op: "reorder-shape", pageId: args.pageId, shapeId: args.shapeId, index: args.index }],
            args.expectedRevn
        );
    }
}

/**
 * Identifier of the file to update.
 */
const FILE_ID_SCHEMA = z.string().min(1).describe("Identifier of the file to update.");

/**
 * Identifier of the page that contains a shape.
 */
const PAGE_ID_REQUIRED_SCHEMA = z.string().min(1).describe("Identifier of the page.");

/**
 * Optional page identifier; when omitted the backend locates the shape's page.
 */
const PAGE_ID_OPTIONAL_SCHEMA = z
    .string()
    .min(1)
    .optional()
    .describe("Optional identifier of the page; when omitted the backend locates the shape's page.");

/**
 * Identifier of a shape.
 */
const SHAPE_ID_SCHEMA = z.string().min(1).describe("Identifier of the shape.");

/**
 * Optional layout attributes map, with camelCase keys converted to kebab transit keywords.
 */
const LAYOUT_ATTRS_SCHEMA = z
    .record(z.string(), z.unknown())
    .describe("Attributes map, with camelCase or kebab-case keys.");

/**
 * Arguments class for SetLayoutTool.
 */
export class SetLayoutArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        shapeId: z.string().min(1).describe("Identifier of the frame or board."),
        layout: z.enum(["flex", "grid"]).describe("Layout type to set on the frame."),
        attrs: LAYOUT_ATTRS_SCHEMA.optional().describe(
            "Optional layout attributes, with camelCase or kebab-case keys."
        ),
        pageId: PAGE_ID_OPTIONAL_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    shapeId!: string;
    layout!: "flex" | "grid";
    attrs?: Record<string, unknown>;
    pageId?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for RemoveLayoutTool.
 */
export class RemoveLayoutArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        shapeId: SHAPE_ID_SCHEMA,
        pageId: PAGE_ID_OPTIONAL_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    shapeId!: string;
    pageId?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for SetChildLayoutTool.
 */
export class SetChildLayoutArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        shapeId: SHAPE_ID_SCHEMA,
        attrs: LAYOUT_ATTRS_SCHEMA.describe("Child layout attributes, with camelCase or kebab-case keys."),
        pageId: PAGE_ID_OPTIONAL_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    shapeId!: string;
    attrs!: Record<string, unknown>;
    pageId?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for SetGridCellTool.
 */
export class SetGridCellArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        shapeId: SHAPE_ID_SCHEMA,
        row: z.number().int().min(1).describe("One-based grid row."),
        column: z.number().int().min(1).describe("One-based grid column."),
        rowSpan: z.number().int().min(1).optional().describe("Optional number of rows spanned."),
        columnSpan: z.number().int().min(1).optional().describe("Optional number of columns spanned."),
        pageId: PAGE_ID_OPTIONAL_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    shapeId!: string;
    row!: number;
    column!: number;
    rowSpan?: number;
    columnSpan?: number;
    pageId?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for CreateGroupTool.
 */
export class CreateGroupArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        pageId: PAGE_ID_REQUIRED_SCHEMA,
        shapeIds: z.array(z.string().min(1)).min(1).describe("Identifiers of the shapes to group."),
        name: z.string().min(1).optional().describe("Optional name of the new group."),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    shapeIds!: string[];
    name?: string;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for UngroupTool.
 */
export class UngroupArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        pageId: PAGE_ID_REQUIRED_SCHEMA,
        shapeId: z.string().min(1).describe("Identifier of the group or frame to ungroup."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    shapeId!: string;
    expectedRevn?: number;
}

/**
 * Arguments class for CloneShapeTool.
 */
export class CloneShapeArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        shapeId: SHAPE_ID_SCHEMA,
        pageId: PAGE_ID_OPTIONAL_SCHEMA,
        deltaX: z.number().optional().describe("Optional horizontal offset of the clone."),
        deltaY: z.number().optional().describe("Optional vertical offset of the clone."),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    shapeId!: string;
    pageId?: string;
    deltaX?: number;
    deltaY?: number;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for CreateShapeFromSvgTool.
 */
export class CreateShapeFromSvgArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        pageId: PAGE_ID_REQUIRED_SCHEMA,
        svg: z.string().min(1).describe("SVG markup to insert."),
        x: z.number().optional().describe("Optional left position of the SVG."),
        y: z.number().optional().describe("Optional top position of the SVG."),
        parentId: PARENT_ID_SCHEMA,
        name: z.string().min(1).optional().describe("Optional name of the created SVG group."),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    svg!: string;
    x?: number;
    y?: number;
    parentId?: string;
    name?: string;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for CreateComponentTool.
 */
export class CreateComponentArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        pageId: PAGE_ID_REQUIRED_SCHEMA,
        shapeIds: z.array(z.string().min(1)).min(1).describe("Identifiers of the shapes to turn into a component."),
        name: z.string().min(1).optional().describe("Optional name of the new component."),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    shapeIds!: string[];
    name?: string;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for InstantiateComponentTool.
 */
export class InstantiateComponentArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        pageId: PAGE_ID_REQUIRED_SCHEMA,
        componentId: z.string().min(1).describe("Identifier of the component to instantiate."),
        x: z.number().describe("Left position of the new instance."),
        y: z.number().describe("Top position of the new instance."),
        parentId: PARENT_ID_SCHEMA,
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    componentId!: string;
    x!: number;
    y!: number;
    parentId?: string;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for DetachComponentTool.
 */
export class DetachComponentArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        pageId: PAGE_ID_REQUIRED_SCHEMA,
        shapeId: z.string().min(1).describe("Identifier of the component instance to detach."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    shapeId!: string;
    expectedRevn?: number;
}

/**
 * Arguments class for DeleteComponentTool.
 */
export class DeleteComponentArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        componentId: z.string().min(1).describe("Identifier of the component to delete."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    componentId!: string;
    expectedRevn?: number;
}

/**
 * Arguments class for AddLibraryColorTool.
 */
export class AddLibraryColorArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        name: z.string().min(1).describe("Name of the new library color."),
        color: z.string().min(1).describe("Hex color value such as #0066FF."),
        opacity: z.number().min(0).max(1).optional().describe("Optional color opacity."),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    name!: string;
    color!: string;
    opacity?: number;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for AddLibraryTypographyTool.
 */
export class AddLibraryTypographyArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        name: z.string().min(1).describe("Name of the new library typography."),
        attrs: LAYOUT_ATTRS_SCHEMA.describe(
            "Typography attributes, with camelCase or kebab-case keys: fontFamily, fontSize, fontWeight, lineHeight, letterSpacing, textTransform, and optional fontId, fontVariantId, fontStyle."
        ),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    name!: string;
    attrs!: Record<string, unknown>;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for AddTokenSetTool.
 */
export class AddTokenSetArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        name: z.string().min(1).describe("Name of the new token set."),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    name!: string;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for AddTokenTool.
 */
export class AddTokenArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        setId: z.string().min(1).describe("Identifier of the token set that will contain the token."),
        name: z.string().min(1).describe("Name of the new token."),
        type: z.string().min(1).describe("Token type, such as color, dimension or typography."),
        value: z.unknown().describe("Token value, such as a hex color or a {token.name} reference."),
        description: z.string().optional().describe("Optional token description."),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    setId!: string;
    name!: string;
    type!: string;
    value!: unknown;
    description?: string;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for AddTokenThemeTool.
 */
export class AddTokenThemeArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        group: z.string().describe("Group name of the new token theme."),
        name: z.string().min(1).describe("Name of the new token theme."),
        sets: z.array(z.string()).optional().describe("Optional names of the token sets to activate."),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    group!: string;
    name!: string;
    sets?: string[];
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for ApplyTokenTool.
 */
export class ApplyTokenArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        shapeId: SHAPE_ID_SCHEMA,
        tokenName: z.string().min(1).describe("Name of the token to apply."),
        properties: z
            .array(z.string().min(1))
            .optional()
            .describe("Optional token properties to apply, such as fill or strokeColor."),
        pageId: PAGE_ID_OPTIONAL_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    shapeId!: string;
    tokenName!: string;
    properties?: string[];
    pageId?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for AddImageTool.
 */
export class AddImageArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        pageId: PAGE_ID_REQUIRED_SCHEMA,
        mediaId: z.string().min(1).describe("Identifier of the uploaded media object."),
        x: z.number().describe("Left position of the image shape."),
        y: z.number().describe("Top position of the image shape."),
        width: z.number().describe("Width of the image shape."),
        height: z.number().describe("Height of the image shape."),
        name: z.string().min(1).optional().describe("Optional name of the image shape."),
        parentId: PARENT_ID_SCHEMA,
        keepAspectRatio: z.boolean().optional().describe("Optional keep-aspect-ratio flag for the image fill."),
        ref: REF_SCHEMA,
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    pageId!: string;
    mediaId!: string;
    x!: number;
    y!: number;
    width!: number;
    height!: number;
    name?: string;
    parentId?: string;
    keepAspectRatio?: boolean;
    ref?: string;
    expectedRevn?: number;
}

/**
 * Arguments class for SetImageFillTool.
 */
export class SetImageFillArgs {
    static schema = {
        fileId: FILE_ID_SCHEMA,
        shapeId: SHAPE_ID_SCHEMA,
        mediaId: z.string().min(1).describe("Identifier of the uploaded media object."),
        pageId: PAGE_ID_OPTIONAL_SCHEMA,
        keepAspectRatio: z.boolean().optional().describe("Optional keep-aspect-ratio flag for the image fill."),
        expectedRevn: EXPECTED_REVN_SCHEMA,
    };

    fileId!: string;
    shapeId!: string;
    mediaId!: string;
    pageId?: string;
    keepAspectRatio?: boolean;
    expectedRevn?: number;
}

/**
 * Tool for setting a flex or grid layout on a frame.
 */
export class SetLayoutTool extends DesignOpsTool<SetLayoutArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, SetLayoutArgs.schema);
    }

    public getToolName(): string {
        return "set_layout";
    }

    public getToolDescription(): string {
        return "Sets a flex or grid layout on a frame or board.";
    }

    protected async executeCore(args: SetLayoutArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "set-layout",
                    pageId: args.pageId,
                    shapeId: args.shapeId,
                    layout: args.layout,
                    attrs: args.attrs,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for removing the layout from a frame.
 */
export class RemoveLayoutTool extends DesignOpsTool<RemoveLayoutArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, RemoveLayoutArgs.schema);
    }

    public getToolName(): string {
        return "remove_layout";
    }

    public getToolDescription(): string {
        return "Removes the layout system from a frame or board.";
    }

    protected async executeCore(args: RemoveLayoutArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "remove-layout",
                    pageId: args.pageId,
                    shapeId: args.shapeId,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for setting child layout properties on a shape.
 */
export class SetChildLayoutTool extends DesignOpsTool<SetChildLayoutArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, SetChildLayoutArgs.schema);
    }

    public getToolName(): string {
        return "set_child_layout";
    }

    public getToolDescription(): string {
        return "Sets layout child properties such as sizing, margins and absolute positioning on a shape.";
    }

    protected async executeCore(args: SetChildLayoutArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "set-child-layout",
                    pageId: args.pageId,
                    shapeId: args.shapeId,
                    attrs: args.attrs,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for positioning a shape in a grid cell.
 */
export class SetGridCellTool extends DesignOpsTool<SetGridCellArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, SetGridCellArgs.schema);
    }

    public getToolName(): string {
        return "set_grid_cell";
    }

    public getToolDescription(): string {
        return "Places a shape in a grid cell of its grid-layout parent.";
    }

    protected async executeCore(args: SetGridCellArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "set-grid-cell",
                    pageId: args.pageId,
                    shapeId: args.shapeId,
                    row: args.row,
                    column: args.column,
                    rowSpan: args.rowSpan,
                    columnSpan: args.columnSpan,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for grouping shapes.
 */
export class CreateGroupTool extends DesignOpsTool<CreateGroupArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateGroupArgs.schema);
    }

    public getToolName(): string {
        return "create_group";
    }

    public getToolDescription(): string {
        return "Groups shapes together into a new group.";
    }

    protected async executeCore(args: CreateGroupArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "group",
                    pageId: args.pageId,
                    shapeIds: args.shapeIds,
                    name: args.name,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for ungrouping a group or frame.
 */
export class UngroupTool extends DesignOpsTool<UngroupArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, UngroupArgs.schema);
    }

    public getToolName(): string {
        return "ungroup";
    }

    public getToolDescription(): string {
        return "Ungroups a group or frame, keeping its children.";
    }

    protected async executeCore(args: UngroupArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [{ op: "ungroup", pageId: args.pageId, shapeId: args.shapeId }],
            args.expectedRevn
        );
    }
}

/**
 * Tool for cloning a shape.
 */
export class CloneShapeTool extends DesignOpsTool<CloneShapeArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CloneShapeArgs.schema);
    }

    public getToolName(): string {
        return "clone_shape";
    }

    public getToolDescription(): string {
        return "Clones a shape, optionally offsetting the copy.";
    }

    protected async executeCore(args: CloneShapeArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "clone-shape",
                    pageId: args.pageId,
                    shapeId: args.shapeId,
                    deltaX: args.deltaX,
                    deltaY: args.deltaY,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for creating shapes from SVG markup.
 */
export class CreateShapeFromSvgTool extends DesignOpsTool<CreateShapeFromSvgArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateShapeFromSvgArgs.schema);
    }

    public getToolName(): string {
        return "create_shape_from_svg";
    }

    public getToolDescription(): string {
        return "Inserts SVG markup as shapes on a page.";
    }

    protected async executeCore(args: CreateShapeFromSvgArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "add-svg",
                    pageId: args.pageId,
                    svg: args.svg,
                    x: args.x,
                    y: args.y,
                    parentId: args.parentId,
                    name: args.name,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for creating a component from shapes.
 */
export class CreateComponentTool extends DesignOpsTool<CreateComponentArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateComponentArgs.schema);
    }

    public getToolName(): string {
        return "create_component";
    }

    public getToolDescription(): string {
        return "Creates a component from one or more shapes.";
    }

    protected async executeCore(args: CreateComponentArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "create-component",
                    pageId: args.pageId,
                    shapeIds: args.shapeIds,
                    name: args.name,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for instantiating a component.
 */
export class InstantiateComponentTool extends DesignOpsTool<InstantiateComponentArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, InstantiateComponentArgs.schema);
    }

    public getToolName(): string {
        return "instantiate_component";
    }

    public getToolDescription(): string {
        return "Creates an instance of a component on a page.";
    }

    protected async executeCore(args: InstantiateComponentArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "instantiate-component",
                    pageId: args.pageId,
                    componentId: args.componentId,
                    x: args.x,
                    y: args.y,
                    parentId: args.parentId,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for detaching a component instance.
 */
export class DetachComponentTool extends DesignOpsTool<DetachComponentArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DetachComponentArgs.schema);
    }

    public getToolName(): string {
        return "detach_component";
    }

    public getToolDescription(): string {
        return "Detaches a component instance from its main component.";
    }

    protected async executeCore(args: DetachComponentArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [{ op: "detach-component", pageId: args.pageId, shapeId: args.shapeId }],
            args.expectedRevn
        );
    }
}

/**
 * Tool for deleting a component.
 */
export class DeleteComponentTool extends DesignOpsTool<DeleteComponentArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DeleteComponentArgs.schema);
    }

    public getToolName(): string {
        return "delete_component";
    }

    public getToolDescription(): string {
        return "Deletes a component from the file's local library.";
    }

    protected async executeCore(args: DeleteComponentArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [{ op: "delete-component", componentId: args.componentId }],
            args.expectedRevn
        );
    }
}

/**
 * Tool for adding a library color.
 */
export class AddLibraryColorTool extends DesignOpsTool<AddLibraryColorArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, AddLibraryColorArgs.schema);
    }

    public getToolName(): string {
        return "add_library_color";
    }

    public getToolDescription(): string {
        return "Adds a color to the file's local library.";
    }

    protected async executeCore(args: AddLibraryColorArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "add-library-color",
                    name: args.name,
                    color: args.color,
                    opacity: args.opacity,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for adding a library typography.
 */
export class AddLibraryTypographyTool extends DesignOpsTool<AddLibraryTypographyArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, AddLibraryTypographyArgs.schema);
    }

    public getToolName(): string {
        return "add_library_typography";
    }

    public getToolDescription(): string {
        return "Adds a typography to the file's local library.";
    }

    protected async executeCore(args: AddLibraryTypographyArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [{ op: "add-library-typography", name: args.name, attrs: args.attrs, ref: args.ref }],
            args.expectedRevn
        );
    }
}

/**
 * Tool for adding a token set.
 */
export class AddTokenSetTool extends DesignOpsTool<AddTokenSetArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, AddTokenSetArgs.schema);
    }

    public getToolName(): string {
        return "add_token_set";
    }

    public getToolDescription(): string {
        return "Adds a token set to the file's token library.";
    }

    protected async executeCore(args: AddTokenSetArgs): Promise<ToolResponse> {
        return this.applyOps(args.fileId, [{ op: "add-token-set", name: args.name, ref: args.ref }], args.expectedRevn);
    }
}

/**
 * Tool for adding a token to a token set.
 */
export class AddTokenTool extends DesignOpsTool<AddTokenArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, AddTokenArgs.schema);
    }

    public getToolName(): string {
        return "add_token";
    }

    public getToolDescription(): string {
        return "Adds a design token to an existing token set.";
    }

    protected async executeCore(args: AddTokenArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "add-token",
                    setId: args.setId,
                    name: args.name,
                    type: args.type,
                    value: args.value,
                    description: args.description,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for adding a token theme.
 */
export class AddTokenThemeTool extends DesignOpsTool<AddTokenThemeArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, AddTokenThemeArgs.schema);
    }

    public getToolName(): string {
        return "add_token_theme";
    }

    public getToolDescription(): string {
        return "Adds a token theme that activates a set of token sets.";
    }

    protected async executeCore(args: AddTokenThemeArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "add-token-theme",
                    group: args.group,
                    name: args.name,
                    sets: args.sets,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for applying a token to a shape.
 */
export class ApplyTokenTool extends DesignOpsTool<ApplyTokenArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ApplyTokenArgs.schema);
    }

    public getToolName(): string {
        return "apply_token";
    }

    public getToolDescription(): string {
        return "Applies an active design token to a shape.";
    }

    protected async executeCore(args: ApplyTokenArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "apply-token",
                    pageId: args.pageId,
                    shapeId: args.shapeId,
                    tokenName: args.tokenName,
                    properties: args.properties,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for creating an image shape from uploaded media.
 */
export class AddImageTool extends DesignOpsTool<AddImageArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, AddImageArgs.schema);
    }

    public getToolName(): string {
        return "add_image";
    }

    public getToolDescription(): string {
        return "Creates an image shape from an uploaded media object.";
    }

    protected async executeCore(args: AddImageArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "add-image",
                    pageId: args.pageId,
                    mediaId: args.mediaId,
                    x: args.x,
                    y: args.y,
                    width: args.width,
                    height: args.height,
                    name: args.name,
                    parentId: args.parentId,
                    keepAspectRatio: args.keepAspectRatio,
                    ref: args.ref,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for setting an image fill on a shape.
 */
export class SetImageFillTool extends DesignOpsTool<SetImageFillArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, SetImageFillArgs.schema);
    }

    public getToolName(): string {
        return "set_image_fill";
    }

    public getToolDescription(): string {
        return "Sets an image fill on an existing shape from uploaded media.";
    }

    protected async executeCore(args: SetImageFillArgs): Promise<ToolResponse> {
        return this.applyOps(
            args.fileId,
            [
                {
                    op: "set-image-fill",
                    pageId: args.pageId,
                    shapeId: args.shapeId,
                    mediaId: args.mediaId,
                    keepAspectRatio: args.keepAspectRatio,
                },
            ],
            args.expectedRevn
        );
    }
}

/**
 * Tool for applying a validated batch of design ops.
 */
export class ApplyDesignOpsTool extends DesignOpsTool<ApplyDesignOpsArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ApplyDesignOpsArgs.schema);
    }

    public getToolName(): string {
        return "apply_design_ops";
    }

    public getToolDescription(): string {
        return "Applies a batch of design ops in one atomic call; the escape hatch for multi-op batches.";
    }

    protected async executeCore(args: ApplyDesignOpsArgs): Promise<ToolResponse> {
        return this.applyOps(args.fileId, validateDesignOps(args.ops), args.expectedRevn);
    }
}

function camelToKebab(key: string): string {
    return key.replace(/([a-z0-9])([A-Z])/g, "$1-$2").toLowerCase();
}

function mapKeysToKebab(attrs: Record<string, unknown>): Record<string, unknown> {
    const mapped: Record<string, unknown> = {};
    for (const [key, value] of Object.entries(attrs)) {
        mapped[camelToKebab(key)] = value;
    }
    return mapped;
}

/**
 * Validates that every op carries an allowed op name.
 *
 * @param ops - Design ops to validate
 */
function validateDesignOps(ops: Record<string, unknown>[]): Record<string, unknown>[] {
    for (const op of ops) {
        const name = op.op;
        if (typeof name !== "string" || !ALLOWED_DESIGN_OP_SET.has(name)) {
            throw new Error(`Unknown design op ${JSON.stringify(name)}; allowed ops: ${ALLOWED_DESIGN_OPS.join(", ")}`);
        }
    }
    return ops;
}
