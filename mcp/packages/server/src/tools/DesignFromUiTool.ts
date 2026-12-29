import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiError } from "../PenpotApiClient";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Penpot anonymous profile identifier, returned when the token does not resolve to a user.
 */
const ANONYMOUS_PROFILE_ID = "00000000-0000-0000-0000-000000000000";

/**
 * Arguments class for GenerateDesignFromUrlTool.
 */
export class GenerateDesignFromUrlArgs {
    static schema = {
        url: z.string().min(1).describe("Absolute http(s) URL of the page to capture."),
        fileId: z.string().min(1).describe("Identifier of the file that will receive the captured image."),
        pageId: z.string().min(1).describe("Identifier of the page that will receive the captured image."),
        name: z.string().min(1).optional().describe("Optional name of the captured image shape."),
        x: z.number().optional().describe("Optional left position of the captured image; defaults to 0."),
        y: z.number().optional().describe("Optional top position of the captured image; defaults to 0."),
        width: z
            .number()
            .positive()
            .optional()
            .describe("Optional width of the captured image; defaults to the capture width."),
        height: z
            .number()
            .positive()
            .optional()
            .describe("Optional height of the captured image; defaults to the capture height."),
        viewportWidth: z
            .number()
            .int()
            .min(320)
            .max(4096)
            .optional()
            .describe("Optional capture viewport width in pixels."),
        viewportHeight: z
            .number()
            .int()
            .min(320)
            .max(4096)
            .optional()
            .describe("Optional capture viewport height in pixels."),
        fullPage: z.boolean().optional().describe("Optional flag to capture the full scrollable page."),
    };

    url!: string;
    fileId!: string;
    pageId!: string;
    name?: string;
    x?: number;
    y?: number;
    width?: number;
    height?: number;
    viewportWidth?: number;
    viewportHeight?: number;
    fullPage?: boolean;
}

interface CaptureResult {
    uri: string;
    width: number;
    height: number;
    mimeType: string;
}

interface ApplyDesignOpsResult {
    revn?: number;
    results?: { id?: string; ref?: string }[];
}

/**
 * Tool for capturing a web page and placing the screenshot as an image in a Penpot file.
 */
export class GenerateDesignFromUrlTool extends PenpotApiTool<GenerateDesignFromUrlArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GenerateDesignFromUrlArgs.schema);
    }

    public getToolName(): string {
        return "generate_design_from_url";
    }

    public getToolDescription(): string {
        return (
            "Captures a screenshot of an external URL and adds it as an image shape to a Penpot page, " +
            "creating a design reference from the live web page."
        );
    }

    protected async executeCore(args: GenerateDesignFromUrlArgs): Promise<ToolResponse> {
        const profile = await this.callPenpot<{ id?: string }>("get-profile");
        if (typeof profile?.id !== "string" || profile.id.length === 0) {
            throw new Error("Could not resolve the user profile id for the Penpot exporter request");
        }
        if (profile.id === ANONYMOUS_PROFILE_ID) {
            throw new Error(
                "The Penpot token did not resolve to an authenticated user; connect with ?userToken=<MCP token from Settings → Integrations>"
            );
        }
        // callPenpot has already verified that the session carries a user token.
        const userToken = this.getSessionContext()?.userToken ?? "";

        const capture = await this.requestCapture(userToken, {
            url: args.url,
            viewportWidth: args.viewportWidth,
            viewportHeight: args.viewportHeight,
            fullPage: args.fullPage,
        });

        const assetPath = extractAssetPath(capture.uri);
        if (!assetPath) {
            throw new Error(`Penpot exporter returned an unexpected resource URI: ${capture.uri}`);
        }
        const bytes = await this.mcpServer.penpotApiClient.fetchAsset(userToken, assetPath);

        const shapeName = args.name ?? "Captured page";
        const media = await this.mcpServer.penpotApiClient.uploadMedia(userToken, args.fileId, {
            name: `${shapeName}.png`,
            mimeType: "image/png",
            bytes,
        });

        const width = args.width ?? capture.width;
        const height = args.height ?? capture.height;
        const result = await this.callPenpot<ApplyDesignOpsResult>("mcp-apply-design-ops", {
            fileId: args.fileId,
            ops: [
                {
                    op: "add-image",
                    pageId: args.pageId,
                    x: args.x ?? 0,
                    y: args.y ?? 0,
                    width,
                    height,
                    mediaId: media.id,
                    name: shapeName,
                    ref: "capture",
                },
            ],
        });

        const captureResult = result?.results?.find((entry) => entry.ref === "capture") ?? result?.results?.[0];
        const boardId = captureResult?.id;
        if (!boardId) {
            throw new Error("Penpot API did not return the created board id");
        }
        return this.jsonResponse({
            boardId,
            mediaId: media.id,
            revn: result.revn,
            width,
            height,
        });
    }

    private async requestCapture(userToken: string, params: Record<string, unknown>): Promise<CaptureResult> {
        try {
            return await this.mcpServer.penpotApiClient.captureUrl(userToken, params);
        } catch (error) {
            const message = error instanceof Error ? error.message : String(error);
            if (message.toLowerCase().includes("exporter")) {
                throw error;
            }
            if (error instanceof PenpotApiError) {
                throw new PenpotApiError(`Penpot exporter request failed: ${error.message}`, {
                    type: error.type,
                    code: error.code,
                    hint: error.hint,
                    explain: error.explain,
                    status: error.status,
                });
            }
            throw new Error(`Penpot exporter request failed: ${message}`);
        }
    }
}

function extractAssetPath(uri: string): string | undefined {
    const match = uri.match(/\/assets\/by-id\/[^?#]+/);
    return match ? match[0] : undefined;
}
