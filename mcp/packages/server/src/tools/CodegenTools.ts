import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Arguments class for GenerateCodeTool.
 */
export class GenerateCodeArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to generate code from."),
        pageId: z.string().min(1).optional().describe("Optional identifier of the page to generate code from."),
        nodeId: z.string().min(1).optional().describe("Optional identifier of the node to generate code from."),
        format: z.enum(["css", "html", "svg"]).describe("Output format of the generated code."),
        includeChildren: z.boolean().optional().describe("Whether to include descendants of the selected shapes."),
    };

    fileId!: string;
    pageId?: string;
    nodeId?: string;
    format!: "css" | "html" | "svg";
    includeChildren?: boolean;
}

/**
 * Tool for generating CSS, HTML or SVG code from a Penpot page or node.
 */
export class GenerateCodeTool extends PenpotApiTool<GenerateCodeArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GenerateCodeArgs.schema);
    }

    public getToolName(): string {
        return "generate_code";
    }

    public getToolDescription(): string {
        return "Generates CSS, HTML or SVG code for a Penpot page or node.";
    }

    protected async executeCore(args: GenerateCodeArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("mcp-generate-code", {
            fileId: args.fileId,
            pageId: args.pageId,
            nodeId: args.nodeId,
            format: args.format,
            includeChildren: args.includeChildren,
        });
        return this.jsonResponse(result);
    }
}
