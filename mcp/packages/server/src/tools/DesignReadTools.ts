import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Arguments class for GetMetadataTool.
 */
export class GetMetadataArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to read."),
        pageId: z.string().min(1).optional().describe("Optional identifier of the page to read."),
        nodeId: z.string().min(1).optional().describe("Optional identifier of the node to read."),
        depth: z.number().int().min(0).optional().describe("Optional maximum tree depth to traverse."),
        maxNodes: z.number().int().min(1).optional().describe("Optional maximum number of nodes to return."),
    };

    fileId!: string;
    pageId?: string;
    nodeId?: string;
    depth?: number;
    maxNodes?: number;
}

/**
 * Arguments class for GetDesignContextTool.
 */
export class GetDesignContextArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to read."),
        pageId: z.string().min(1).optional().describe("Optional identifier of the page to read."),
        nodeId: z.string().min(1).optional().describe("Optional identifier of the node to read."),
        depth: z.number().int().min(0).optional().describe("Optional maximum tree depth to traverse."),
        maxNodes: z.number().int().min(1).optional().describe("Optional maximum number of nodes to return."),
    };

    fileId!: string;
    pageId?: string;
    nodeId?: string;
    depth?: number;
    maxNodes?: number;
}

/**
 * Arguments class for GetVariableDefsTool.
 */
export class GetVariableDefsArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file whose token definitions are read."),
    };

    fileId!: string;
}

/**
 * Tool for retrieving a file's metadata summary.
 */
export class GetMetadataTool extends PenpotApiTool<GetMetadataArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GetMetadataArgs.schema);
    }

    public getToolName(): string {
        return "get_metadata";
    }

    public getToolDescription(): string {
        return "Retrieves a summary of a Penpot file's pages and node tree.";
    }

    protected async executeCore(args: GetMetadataArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("mcp-get-metadata", {
            fileId: args.fileId,
            pageId: args.pageId,
            nodeId: args.nodeId,
            depth: args.depth,
            maxNodes: args.maxNodes,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for retrieving a file's design context.
 */
export class GetDesignContextTool extends PenpotApiTool<GetDesignContextArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GetDesignContextArgs.schema);
    }

    public getToolName(): string {
        return "get_design_context";
    }

    public getToolDescription(): string {
        return "Retrieves the design context of a Penpot file, page or node.";
    }

    protected async executeCore(args: GetDesignContextArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("mcp-get-design-context", {
            fileId: args.fileId,
            pageId: args.pageId,
            nodeId: args.nodeId,
            depth: args.depth,
            maxNodes: args.maxNodes,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for retrieving a file's token definitions.
 */
export class GetVariableDefsTool extends PenpotApiTool<GetVariableDefsArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GetVariableDefsArgs.schema);
    }

    public getToolName(): string {
        return "get_variable_defs";
    }

    public getToolDescription(): string {
        return "Retrieves the token definitions of a Penpot file.";
    }

    protected async executeCore(args: GetVariableDefsArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("mcp-get-token-defs", { fileId: args.fileId });
        return this.jsonResponse(result);
    }
}
