import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Arguments class for GetCommentsTool.
 */
export class GetCommentsArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file whose comment threads are listed."),
    };

    fileId!: string;
}

/**
 * Arguments class for CreateCommentThreadTool.
 */
export class CreateCommentThreadArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file that contains the comment thread."),
        pageId: z.string().min(1).describe("Identifier of the page that contains the comment thread."),
        frameId: z.string().min(1).describe("Identifier of the frame that contains the comment thread."),
        position: z
            .object({
                x: z.number(),
                y: z.number(),
            })
            .describe("Position of the comment thread within the page."),
        content: z.string().min(1).describe("Text content of the opening comment."),
    };

    fileId!: string;
    pageId!: string;
    frameId!: string;
    position!: { x: number; y: number };
    content!: string;
}

/**
 * Arguments class for ReplyCommentTool.
 */
export class ReplyCommentArgs {
    static schema = {
        threadId: z.string().min(1).describe("Identifier of the comment thread to reply to."),
        content: z.string().min(1).describe("Text content of the reply."),
    };

    threadId!: string;
    content!: string;
}

/**
 * Arguments class for ResolveCommentThreadTool.
 */
export class ResolveCommentThreadArgs {
    static schema = {
        threadId: z.string().min(1).describe("Identifier of the comment thread to update."),
        isResolved: z.boolean().describe("Whether the comment thread is resolved."),
    };

    threadId!: string;
    isResolved!: boolean;
}

/**
 * Tool for listing the comment threads of a file.
 */
export class GetCommentsTool extends PenpotApiTool<GetCommentsArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GetCommentsArgs.schema);
    }

    public getToolName(): string {
        return "get_comments";
    }

    public getToolDescription(): string {
        return "Lists the comment threads of a file.";
    }

    protected async executeCore(args: GetCommentsArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-comment-threads", { fileId: args.fileId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for creating a comment thread on a file.
 */
export class CreateCommentThreadTool extends PenpotApiTool<CreateCommentThreadArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateCommentThreadArgs.schema);
    }

    public getToolName(): string {
        return "create_comment_thread";
    }

    public getToolDescription(): string {
        return "Creates a comment thread on a page of a file.";
    }

    protected async executeCore(args: CreateCommentThreadArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("create-comment-thread", {
            fileId: args.fileId,
            pageId: args.pageId,
            frameId: args.frameId,
            position: args.position,
            content: args.content,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for replying to a comment thread.
 */
export class ReplyCommentTool extends PenpotApiTool<ReplyCommentArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ReplyCommentArgs.schema);
    }

    public getToolName(): string {
        return "reply_comment";
    }

    public getToolDescription(): string {
        return "Adds a comment to an existing comment thread.";
    }

    protected async executeCore(args: ReplyCommentArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("create-comment", {
            threadId: args.threadId,
            content: args.content,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for resolving or reopening a comment thread.
 */
export class ResolveCommentThreadTool extends PenpotApiTool<ResolveCommentThreadArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ResolveCommentThreadArgs.schema);
    }

    public getToolName(): string {
        return "resolve_comment_thread";
    }

    public getToolDescription(): string {
        return "Marks a comment thread as resolved or unresolved.";
    }

    protected async executeCore(args: ResolveCommentThreadArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("update-comment-thread", {
            id: args.threadId,
            isResolved: args.isResolved,
        });
        return this.jsonResponse(result);
    }
}
