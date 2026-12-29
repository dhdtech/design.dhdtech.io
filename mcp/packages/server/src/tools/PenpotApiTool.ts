import { z } from "zod";
import { Tool } from "../Tool";
import { TextResponse } from "../ToolResponse";
import { MISSING_USER_TOKEN_MESSAGE } from "../PenpotApiClient";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Base class for tools that call the Penpot backend API without a connected plugin.
 */
export abstract class PenpotApiTool<TArgs extends object> extends Tool<TArgs> {
    protected constructor(mcpServer: PenpotMcpServer, inputSchema: z.ZodRawShape) {
        super(mcpServer, inputSchema);
    }

    /**
     * Calls a Penpot backend RPC command using the token from the current session context.
     *
     * @param command - RPC command name
     * @param params - Command parameters, with camelCase keys converted to kebab-case keywords
     */
    protected async callPenpot<T>(command: string, params?: Record<string, unknown>): Promise<T> {
        const userToken = this.getSessionContext()?.userToken;
        if (!userToken) {
            throw new Error(MISSING_USER_TOKEN_MESSAGE);
        }
        return this.mcpServer.penpotApiClient.call<T>(userToken, command, params);
    }

    /**
     * Builds a JSON text response for a Penpot API result.
     *
     * An empty backend response normalizes to `undefined`, which is serialized as `"null"`.
     *
     * @param result - Result returned by the Penpot API
     */
    protected jsonResponse(result: unknown): TextResponse {
        if (result === undefined) {
            return new TextResponse("null");
        }
        return new TextResponse(JSON.stringify(result, null, 2));
    }
}
