import { z } from "zod";
import { PNGResponse, TextResponse, type ToolResponse } from "../ToolResponse";
import { PenpotApiError } from "../PenpotApiClient";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Penpot root frame identifier, used to export an entire page when no node is given.
 */
const ROOT_FRAME_ID = "00000000-0000-0000-0000-000000000000";

/**
 * Arguments class for GetScreenshotTool.
 */
export class GetScreenshotArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to export from."),
        pageId: z.string().min(1).describe("Identifier of the page containing the node."),
        nodeId: z
            .string()
            .min(1)
            .optional()
            .describe("Optional identifier of the node to export; defaults to the whole page."),
        format: z.enum(["png", "svg"]).default("png").describe("The image format, either 'png' (default) or 'svg'."),
        scale: z.number().positive().optional().describe("Optional export scale factor; defaults to 1."),
    };

    fileId!: string;
    pageId!: string;
    nodeId?: string;
    format: "png" | "svg" = "png";
    scale?: number;
}

/**
 * Tool for exporting a screenshot of a file, page or node via the Penpot exporter.
 */
export class GetScreenshotTool extends PenpotApiTool<GetScreenshotArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GetScreenshotArgs.schema);
    }

    public getToolName(): string {
        return "get_screenshot";
    }

    public getToolDescription(): string {
        return "Exports a screenshot of a Penpot file, page or node as a PNG or SVG image.";
    }

    protected async executeCore(args: GetScreenshotArgs): Promise<ToolResponse> {
        const format = args.format ?? "png";
        const profile = await this.callPenpot<{ id?: string }>("get-profile");
        if (typeof profile?.id !== "string" || profile.id.length === 0) {
            throw new Error("Could not resolve the user profile id for the Penpot exporter request");
        }
        if (profile.id === ROOT_FRAME_ID) {
            throw new Error(
                "The Penpot token did not resolve to an authenticated user; connect with ?userToken=<MCP token from Settings → Integrations>"
            );
        }
        // callPenpot has already verified that the session carries a user token.
        const userToken = this.getSessionContext()?.userToken ?? "";

        const result = await this.requestExport(userToken, {
            cmd: "export-shapes",
            wait: true,
            isWasm: true,
            profileId: profile.id,
            exports: [
                {
                    fileId: args.fileId,
                    pageId: args.pageId,
                    objectId: args.nodeId ?? ROOT_FRAME_ID,
                    type: format,
                    scale: args.scale ?? 1,
                    suffix: "",
                    name: "screenshot",
                },
            ],
        });

        const uri = typeof result?.uri === "string" ? result.uri : undefined;
        if (!uri) {
            throw new Error("Penpot exporter response did not include a resource URI");
        }
        const assetPath = extractAssetPath(uri);
        if (!assetPath) {
            throw new Error(`Penpot exporter returned an unexpected resource URI: ${uri}`);
        }

        const bytes = await this.mcpServer.penpotApiClient.fetchAsset(userToken, assetPath);
        if (format === "svg") {
            return new TextResponse(Buffer.from(bytes).toString("utf-8"));
        }
        return new PNGResponse(bytes);
    }

    private async requestExport(userToken: string, params: Record<string, unknown>): Promise<Record<string, unknown>> {
        try {
            return await this.mcpServer.penpotApiClient.exportShapes(userToken, params);
        } catch (error) {
            const message = error instanceof Error ? error.message : String(error);
            if (message.toLowerCase().includes("exporter")) {
                throw error;
            }
            const detail = error instanceof PenpotApiError ? error.toString() : message;
            throw new Error(`Penpot exporter request failed: ${detail}`);
        }
    }
}

function extractAssetPath(uri: string): string | undefined {
    const match = uri.match(/\/assets\/by-id\/[^?#]+/);
    return match ? match[0] : undefined;
}
