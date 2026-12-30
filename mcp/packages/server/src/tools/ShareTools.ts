import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Arguments class for CreateShareLinkTool.
 */
export class CreateShareLinkArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to share."),
        pageIds: z.array(z.string().min(1)).describe("Identifiers of the pages exposed by the share link."),
        whoComment: z.string().max(250).describe("Who may comment through the share link."),
        whoInspect: z.string().max(250).describe("Who may inspect through the share link."),
    };

    fileId!: string;
    pageIds!: string[];
    whoComment!: string;
    whoInspect!: string;
}

/**
 * Arguments class for DeleteShareLinkTool.
 */
export class DeleteShareLinkArgs {
    static schema = {
        shareLinkId: z.string().min(1).describe("Identifier of the share link to delete."),
    };

    shareLinkId!: string;
}

/**
 * Tool for creating a share link for a file.
 */
export class CreateShareLinkTool extends PenpotApiTool<CreateShareLinkArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateShareLinkArgs.schema);
    }

    public getToolName(): string {
        return "create_share_link";
    }

    public getToolDescription(): string {
        return "Creates a share link exposing selected pages of a file.";
    }

    protected async executeCore(args: CreateShareLinkArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("create-share-link", {
            fileId: args.fileId,
            pages: args.pageIds,
            whoComment: args.whoComment,
            whoInspect: args.whoInspect,
        });

        const shareId =
            result !== null && typeof result === "object" && "id" in result
                ? (result as { id?: unknown }).id
                : undefined;
        const publicOrigin = this.publicOrigin();
        const firstPageId = args.pageIds[0];

        if (typeof shareId === "string" && publicOrigin && firstPageId) {
            const params = new URLSearchParams({
                screen: "viewer",
                "file-id": args.fileId,
                "share-id": shareId,
                "page-id": firstPageId,
                index: "0",
            });
            return this.jsonResponse({
                ...(result as Record<string, unknown>),
                viewerUrl: `${publicOrigin}/?${params.toString()}`,
            });
        }

        return this.jsonResponse(result);
    }

    private publicOrigin(): string {
        const authUri = process.env.PENPOT_MCP_AUTH_URI;
        if (!authUri) {
            return "";
        }
        try {
            return new URL(authUri).origin;
        } catch {
            return "";
        }
    }
}

/**
 * Tool for deleting a share link.
 */
export class DeleteShareLinkTool extends PenpotApiTool<DeleteShareLinkArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DeleteShareLinkArgs.schema);
    }

    public getToolName(): string {
        return "delete_share_link";
    }

    public getToolDescription(): string {
        return "Deletes a share link.";
    }

    protected async executeCore(args: DeleteShareLinkArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("delete-share-link", { id: args.shareLinkId });
        return this.jsonResponse(result);
    }
}
