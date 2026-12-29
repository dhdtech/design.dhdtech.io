import transit from "transit-js";

/**
 * Error message shown when a server-side tool is called without an MCP user token.
 */
export const MISSING_USER_TOKEN_MESSAGE =
    "No Penpot user token in this request; connect with ?userToken=<MCP token from Settings → Integrations>";

/**
 * Error raised when the Penpot API or exporter rejects a request or is unreachable.
 */
export class PenpotApiError extends Error {
    public readonly type?: string;
    public readonly code?: string;
    public readonly hint?: string;
    public readonly explain?: unknown;
    public readonly status?: number;

    constructor(
        message: string,
        options: { type?: string; code?: string; hint?: string; explain?: unknown; status?: number } = {}
    ) {
        super(message);
        this.name = "PenpotApiError";
        this.type = options.type;
        this.code = options.code;
        this.hint = options.hint;
        this.explain = options.explain;
        this.status = options.status;
    }

    public toString(): string {
        const details: string[] = [];
        if (this.type) {
            details.push(`type=${this.type}`);
        }
        if (this.code) {
            details.push(`code=${this.code}`);
        }
        if (this.hint) {
            details.push(`hint=${this.hint}`);
        }
        if (this.explain !== undefined) {
            details.push(`explain=${formatExplain(this.explain)}`);
        }
        const suffix = details.length > 0 ? ` (${details.join("; ")})` : "";
        return `${this.name}: ${this.message}${suffix}`;
    }
}

/**
 * Client for calling the Penpot backend RPC API and exporter with a user's MCP token.
 */
export class PenpotApiClient {
    private readonly apiUri: string;
    private readonly exporterUri: string;

    /**
     * Creates a new Penpot API client.
     *
     * @param apiUri - Base URI of the Penpot backend API
     * @param exporterUri - Base URI of the Penpot exporter service
     */
    constructor(apiUri: string, exporterUri: string) {
        this.apiUri = stripTrailingSlash(apiUri);
        this.exporterUri = stripTrailingSlash(exporterUri);
    }

    /**
     * Calls a Penpot backend RPC command and returns the normalized result.
     *
     * @param userToken - MCP user token used for authentication
     * @param command - RPC command name
     * @param params - Command parameters, with camelCase keys converted to kebab-case keywords
     */
    public async call<T = unknown>(
        userToken: string,
        command: string,
        params: Record<string, unknown> = {}
    ): Promise<T> {
        this.requireToken(userToken);
        const url = `${this.apiUri}/api/rpc/command/${command}`;
        const body = encodeTransit(params);
        const response = await this.fetchChecked(
            url,
            {
                method: "POST",
                headers: this.jsonHeaders(userToken),
                body,
            },
            "Penpot API"
        );
        return this.readResponse<T>(response, "Penpot API");
    }

    /**
     * Fetches a binary asset with the given user token.
     *
     * @param userToken - MCP user token used for authentication
     * @param assetPath - Asset path, such as `/assets/by-id/<id>`
     */
    public async fetchAsset(userToken: string, assetPath: string): Promise<Uint8Array> {
        this.requireToken(userToken);
        const url = `${this.apiUri}${assetPath}`;
        const response = await this.fetchChecked(
            url,
            {
                method: "GET",
                headers: { Authorization: `Token ${userToken}` },
            },
            "Penpot API"
        );
        if (!response.ok) {
            await this.throwError(response, "Penpot API");
        }
        return new Uint8Array(await response.arrayBuffer());
    }

    /**
     * Uploads a media file to a Penpot file as a multipart form request.
     *
     * @param userToken - MCP user token used for authentication
     * @param fileId - Identifier of the Penpot file that will own the media
     * @param file - File name, MIME type and raw bytes to upload
     */
    public async uploadMedia(
        userToken: string,
        fileId: string,
        file: { name: string; mimeType: string; bytes: Uint8Array }
    ): Promise<{ id: string; name: string; width: number; height: number; mtype: string }> {
        this.requireToken(userToken);
        const url = `${this.apiUri}/api/main/methods/upload-file-media-object`;
        const form = new FormData();
        form.append("file-id", fileId);
        form.append("is-local", "true");
        form.append("name", file.name);
        const buffer = new ArrayBuffer(file.bytes.byteLength);
        new Uint8Array(buffer).set(file.bytes);
        form.append("content", new Blob([buffer], { type: file.mimeType }), file.name);
        const response = await this.fetchChecked(
            url,
            {
                method: "POST",
                headers: {
                    Authorization: `Token ${userToken}`,
                    Accept: "application/transit+json",
                },
                body: form,
            },
            "Penpot API"
        );
        return this.readResponse<{ id: string; name: string; width: number; height: number; mtype: string }>(
            response,
            "Penpot API"
        );
    }

    /**
     * Requests shape exports from the Penpot exporter service.
     *
     * @param userToken - MCP user token used for authentication
     * @param params - Exporter parameters; `cmd` and each export `type` are encoded as Transit keywords
     */
    public async exportShapes(userToken: string, params: Record<string, unknown>): Promise<Record<string, unknown>> {
        this.requireToken(userToken);
        const url = `${this.exporterUri}/api/export`;
        const body = encodeTransit(prepareExportParams(params));
        const response = await this.fetchChecked(
            url,
            {
                method: "POST",
                headers: this.jsonHeaders(userToken),
                body,
            },
            "Penpot exporter"
        );
        return this.readResponse<Record<string, unknown>>(response, "Penpot exporter");
    }

    /**
     * Captures a screenshot of an external URL via the Penpot exporter service.
     *
     * @param userToken - MCP user token used for authentication
     * @param params - Capture parameters, with camelCase keys converted to kebab-case keywords; `fullPage` becomes `:full-page?`
     */
    public async captureUrl(
        userToken: string,
        params: Record<string, unknown>
    ): Promise<{ uri: string; width: number; height: number; mimeType: string }> {
        this.requireToken(userToken);
        const url = `${this.exporterUri}/api/export/capture`;
        const body = encodeTransit(prepareCaptureParams(params));
        const response = await this.fetchChecked(
            url,
            {
                method: "POST",
                headers: this.jsonHeaders(userToken),
                body,
            },
            "Penpot exporter"
        );
        const result = await this.readResponse<Record<string, unknown>>(response, "Penpot exporter");
        const mimeType = result?.mimeType ?? result?.["mime-type"];
        return {
            uri: String(result?.uri ?? ""),
            width: Number(result?.width ?? 0),
            height: Number(result?.height ?? 0),
            mimeType: typeof mimeType === "string" ? mimeType : "image/png",
        };
    }

    private requireToken(userToken: string): void {
        if (!userToken) {
            throw new Error(MISSING_USER_TOKEN_MESSAGE);
        }
    }

    private jsonHeaders(userToken: string): Record<string, string> {
        return {
            Authorization: `Token ${userToken}`,
            "Content-Type": "application/transit+json",
            Accept: "application/transit+json",
        };
    }

    private async fetchChecked(url: string, init: RequestInit, service: string): Promise<Response> {
        try {
            return await fetch(url, init);
        } catch (cause) {
            throw new PenpotApiError(`${service} at ${url} is unreachable: ${errorMessage(cause)}`);
        }
    }

    private async readResponse<T>(response: Response, service: string): Promise<T> {
        if (!response.ok) {
            await this.throwError(response, service);
        }
        const text = await response.text();
        if (!text.trim()) {
            return undefined as T;
        }
        if (isEventStream(response.headers.get("content-type"), text)) {
            return this.readSseResponse<T>(text, response.status, service);
        }
        return decodeTransit(text, service, response.status) as T;
    }

    private readSseResponse<T>(text: string, status: number, service: string): T {
        let lastPayload: unknown = undefined;
        let hasPayload = false;
        for (const event of parseSseEvents(text)) {
            const payload = decodeTransit(event.data, service, status);
            if (event.event === "error") {
                throw errorFromPayload(payload, service, status);
            }
            if (event.event === "end") {
                return payload as T;
            }
            if (event.event !== "progress") {
                lastPayload = payload;
                hasPayload = true;
            }
        }
        if (hasPayload) {
            return lastPayload as T;
        }
        return undefined as T;
    }

    private async throwError(response: Response, service: string): Promise<never> {
        const text = await response.text();
        let payload: unknown = {};
        try {
            if (text.trim()) {
                payload = normalizeTransit(transit.reader("json").read(text));
            }
        } catch {
            // ignore malformed error payloads and fall back to the HTTP status
        }
        throw errorFromPayload(payload, service, response.status);
    }
}

function stripTrailingSlash(uri: string): string {
    return uri.replace(/\/+$/, "");
}

function isEventStream(contentType: string | null, text: string): boolean {
    if ((contentType ?? "").toLowerCase().includes("text/event-stream")) {
        return true;
    }
    const trimmed = text.trimStart();
    return trimmed.startsWith("event:") || trimmed.startsWith("data:");
}

interface SseEvent {
    event: string;
    data: string;
}

function parseSseEvents(text: string): SseEvent[] {
    const events: SseEvent[] = [];
    let eventName = "message";
    let dataLines: string[] = [];
    const flush = (): void => {
        if (dataLines.length > 0) {
            events.push({ event: eventName, data: dataLines.join("\n") });
        }
        eventName = "message";
        dataLines = [];
    };
    for (const line of text.split(/\r?\n/)) {
        if (line === "") {
            flush();
            continue;
        }
        if (line.startsWith(":")) {
            continue;
        }
        const colon = line.indexOf(":");
        const field = colon === -1 ? line : line.slice(0, colon);
        let value = colon === -1 ? "" : line.slice(colon + 1);
        if (value.startsWith(" ")) {
            value = value.slice(1);
        }
        if (field === "event") {
            eventName = value;
        } else if (field === "data") {
            dataLines.push(value);
        }
    }
    flush();
    return events;
}

function decodeTransit(text: string, service: string, status: number): unknown {
    try {
        return normalizeTransit(transit.reader("json").read(text));
    } catch (cause) {
        throw new PenpotApiError(`Invalid response from ${service}: ${errorMessage(cause)}`, { status });
    }
}

function errorFromPayload(payload: unknown, service: string, status: number): PenpotApiError {
    const record =
        payload && typeof payload === "object" && !Array.isArray(payload) ? (payload as Record<string, unknown>) : {};
    const type = stringField(record.type);
    const code = stringField(record.code);
    const hint = stringField(record.hint);
    const explain = record.explain;
    const message = hint ?? `${service} request failed with status ${status}`;
    return new PenpotApiError(message, { type, code, hint, explain, status });
}

function stringField(value: unknown): string | undefined {
    return typeof value === "string" ? value : undefined;
}

function errorMessage(cause: unknown): string {
    return cause instanceof Error ? cause.message : String(cause);
}

function formatExplain(explain: unknown): string {
    if (typeof explain === "string") {
        return explain;
    }
    try {
        return JSON.stringify(explain);
    } catch {
        return String(explain);
    }
}

function keywordName(keyword: unknown): string {
    const text = String(keyword);
    return text.startsWith(":") ? text.slice(1) : text;
}

function normalizeKey(key: unknown): string {
    if (typeof key === "string") {
        return key;
    }
    if (transit.isKeyword(key) || transit.isSymbol(key) || transit.isUUID(key)) {
        return keywordName(key);
    }
    return String(key);
}

function normalizeTransit(value: unknown): unknown {
    if (value === null || value === undefined || typeof value !== "object") {
        return value;
    }
    if (transit.isKeyword(value)) {
        return keywordName(value);
    }
    if (transit.isUUID(value) || transit.isSymbol(value)) {
        return String(value);
    }
    if (transit.isSet(value)) {
        return Array.from(value, (item) => normalizeTransit(item));
    }
    if (transit.isMap(value)) {
        const result: Record<string, unknown> = {};
        const map = value as Map<unknown, unknown>;
        map.forEach((entry, key) => {
            result[normalizeKey(key)] = normalizeTransit(entry);
        });
        return result;
    }
    if (Array.isArray(value)) {
        return value.map((item) => normalizeTransit(item));
    }
    return value;
}

function toKebabCase(key: string): string {
    return key.replace(/([a-z0-9])([A-Z])/g, "$1-$2").toLowerCase();
}

function toTransitValue(value: unknown): unknown {
    if (value === null || value === undefined || typeof value !== "object") {
        return value;
    }
    if (transit.isKeyword(value)) {
        return value;
    }
    if (Array.isArray(value)) {
        return value.map((item) => toTransitValue(item));
    }
    const entries: unknown[] = [];
    for (const [key, entry] of Object.entries(value as Record<string, unknown>)) {
        if (entry === undefined) {
            continue;
        }
        entries.push(transit.keyword(toKebabCase(key)), toTransitValue(entry));
    }
    return transit.map(entries);
}

function encodeTransit(value: unknown): string {
    return transit.writer("json").write(toTransitValue(value));
}

function toKeyword(value: string): unknown {
    return transit.keyword(value.replace(/^~?:/, ""));
}

function prepareCaptureParams(params: Record<string, unknown>): Record<string, unknown> {
    const prepared: Record<string, unknown> = { ...params };
    if ("fullPage" in prepared) {
        prepared["fullPage?"] = prepared.fullPage;
        delete prepared.fullPage;
    }
    return prepared;
}

function prepareExportParams(params: Record<string, unknown>): Record<string, unknown> {
    const prepared: Record<string, unknown> = { ...params };
    if (typeof prepared.cmd === "string") {
        prepared.cmd = toKeyword(prepared.cmd);
    }
    if (Array.isArray(prepared.exports)) {
        prepared.exports = prepared.exports.map((item) => {
            if (item && typeof item === "object" && !Array.isArray(item)) {
                const record = item as Record<string, unknown>;
                if (typeof record.type === "string") {
                    return { ...record, type: toKeyword(record.type) };
                }
            }
            return item;
        });
    }
    return prepared;
}
