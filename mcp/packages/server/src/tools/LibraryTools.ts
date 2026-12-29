import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Arguments class for ListFileLibrariesTool.
 */
export class ListFileLibrariesArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file whose linked libraries are listed."),
    };

    fileId!: string;
}

/**
 * Arguments class for GetLibraryUsageTool.
 */
export class GetLibraryUsageArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file whose library usage is queried."),
    };

    fileId!: string;
}

/**
 * Arguments class for ListLibraryReferencesTool.
 */
export class ListLibraryReferencesArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file whose library references are listed."),
    };

    fileId!: string;
}

/**
 * Arguments class for ConnectLibraryTool.
 */
export class ConnectLibraryArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file that will use the library."),
        libraryId: z.string().min(1).describe("Identifier of the library file to link."),
    };

    fileId!: string;
    libraryId!: string;
}

/**
 * Arguments class for DisconnectLibraryTool.
 */
export class DisconnectLibraryArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file that uses the library."),
        libraryId: z.string().min(1).describe("Identifier of the library file to unlink."),
    };

    fileId!: string;
    libraryId!: string;
}

/**
 * Arguments class for ListTeamSharedFilesTool.
 */
export class ListTeamSharedFilesArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team whose shared files are listed."),
    };

    teamId!: string;
}

/**
 * Arguments class for ListRecentFilesTool.
 */
export class ListRecentFilesArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team whose recent files are listed."),
    };

    teamId!: string;
}

/**
 * Tool for listing the libraries linked to a file.
 */
export class ListFileLibrariesTool extends PenpotApiTool<ListFileLibrariesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListFileLibrariesArgs.schema);
    }

    public getToolName(): string {
        return "list_file_libraries";
    }

    public getToolDescription(): string {
        return "Lists the shared libraries linked to a Penpot file.";
    }

    protected async executeCore(args: ListFileLibrariesArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-file-libraries", { fileId: args.fileId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for reporting where a library file is used.
 */
export class GetLibraryUsageTool extends PenpotApiTool<GetLibraryUsageArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GetLibraryUsageArgs.schema);
    }

    public getToolName(): string {
        return "get_library_usage";
    }

    public getToolDescription(): string {
        return "Reports the files and libraries that use a library file.";
    }

    protected async executeCore(args: GetLibraryUsageArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-library-usage", { fileId: args.fileId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for listing the files that reference a library file.
 */
export class ListLibraryReferencesTool extends PenpotApiTool<ListLibraryReferencesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListLibraryReferencesArgs.schema);
    }

    public getToolName(): string {
        return "list_library_references";
    }

    public getToolDescription(): string {
        return "Lists the files that contain references to a library file.";
    }

    protected async executeCore(args: ListLibraryReferencesArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-library-file-references", { fileId: args.fileId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for linking a library file to a file.
 */
export class ConnectLibraryTool extends PenpotApiTool<ConnectLibraryArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ConnectLibraryArgs.schema);
    }

    public getToolName(): string {
        return "connect_library";
    }

    public getToolDescription(): string {
        return "Links a shared library file to a Penpot file.";
    }

    protected async executeCore(args: ConnectLibraryArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("link-file-to-library", {
            fileId: args.fileId,
            libraryId: args.libraryId,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for unlinking a library file from a file.
 */
export class DisconnectLibraryTool extends PenpotApiTool<DisconnectLibraryArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DisconnectLibraryArgs.schema);
    }

    public getToolName(): string {
        return "disconnect_library";
    }

    public getToolDescription(): string {
        return "Unlinks a shared library file from a Penpot file.";
    }

    protected async executeCore(args: DisconnectLibraryArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("unlink-file-from-library", {
            fileId: args.fileId,
            libraryId: args.libraryId,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for listing the shared files of a team.
 */
export class ListTeamSharedFilesTool extends PenpotApiTool<ListTeamSharedFilesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListTeamSharedFilesArgs.schema);
    }

    public getToolName(): string {
        return "list_team_shared_files";
    }

    public getToolDescription(): string {
        return "Lists the files shared as libraries within a team.";
    }

    protected async executeCore(args: ListTeamSharedFilesArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-team-shared-files", { teamId: args.teamId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for listing the recently opened files of a team.
 */
export class ListRecentFilesTool extends PenpotApiTool<ListRecentFilesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListRecentFilesArgs.schema);
    }

    public getToolName(): string {
        return "list_recent_files";
    }

    public getToolDescription(): string {
        return "Lists the recently opened files of a team.";
    }

    protected async executeCore(args: ListRecentFilesArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-team-recent-files", { teamId: args.teamId });
        return this.jsonResponse(result);
    }
}
