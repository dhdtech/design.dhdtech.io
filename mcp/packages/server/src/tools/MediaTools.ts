import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { MISSING_USER_TOKEN_MESSAGE } from "../PenpotApiClient";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Arguments class for UploadImageFromUrlTool.
 */
export class UploadImageFromUrlArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file that will own the uploaded image."),
        url: z.string().min(1).describe("URL of the image to download and store as file media."),
        name: z.string().min(1).optional().describe("Optional display name for the uploaded image."),
    };

    fileId!: string;
    url!: string;
    name?: string;
}

/**
 * Arguments class for UploadImageTool.
 */
export class UploadImageArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file that will own the uploaded image."),
        name: z.string().min(1).describe("File name for the uploaded image."),
        mimeType: z.string().min(1).describe("MIME type of the image, such as image/png."),
        dataBase64: z.string().min(1).describe("Base64-encoded image bytes."),
    };

    fileId!: string;
    name!: string;
    mimeType!: string;
    dataBase64!: string;
}

/**
 * Tool for creating a file media object from a remote image URL.
 */
export class UploadImageFromUrlTool extends PenpotApiTool<UploadImageFromUrlArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, UploadImageFromUrlArgs.schema);
    }

    public getToolName(): string {
        return "upload_image_from_url";
    }

    public getToolDescription(): string {
        return "Downloads an image from a URL and stores it as a media object in a Penpot file.";
    }

    protected async executeCore(args: UploadImageFromUrlArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("create-file-media-object-from-url", {
            fileId: args.fileId,
            isLocal: true,
            url: args.url,
            name: args.name,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for uploading base64-encoded image bytes as file media.
 */
export class UploadImageTool extends PenpotApiTool<UploadImageArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, UploadImageArgs.schema);
    }

    public getToolName(): string {
        return "upload_image";
    }

    public getToolDescription(): string {
        return "Uploads base64-encoded image bytes as a media object in a Penpot file.";
    }

    protected async executeCore(args: UploadImageArgs): Promise<ToolResponse> {
        const userToken = this.getSessionContext()?.userToken;
        if (!userToken) {
            throw new Error(MISSING_USER_TOKEN_MESSAGE);
        }
        const bytes = new Uint8Array(Buffer.from(args.dataBase64, "base64"));
        const result = await this.mcpServer.penpotApiClient.uploadMedia(userToken, args.fileId, {
            name: args.name,
            mimeType: args.mimeType,
            bytes,
        });
        return this.jsonResponse(result);
    }
}
