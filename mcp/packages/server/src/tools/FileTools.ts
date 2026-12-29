import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Arguments class for GetFileTool.
 */
export class GetFileArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to retrieve."),
        features: z.array(z.string()).optional().describe("Optional client feature flags for the file."),
    };

    fileId!: string;
    features?: string[];
}

/**
 * Arguments class for CreateFileTool.
 */
export class CreateFileArgs {
    static schema = {
        projectId: z.string().min(1).describe("Identifier of the project that will contain the new file."),
        name: z.string().min(1).max(250).describe("Name of the new file."),
        isShared: z.boolean().optional().describe("Whether the new file is shared."),
    };

    projectId!: string;
    name!: string;
    isShared?: boolean;
}

/**
 * Arguments class for RenameFileTool.
 */
export class RenameFileArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to rename."),
        name: z.string().min(1).max(250).describe("New name of the file."),
    };

    fileId!: string;
    name!: string;
}

/**
 * Arguments class for DeleteFileTool.
 */
export class DeleteFileArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to delete."),
    };

    fileId!: string;
}

/**
 * Arguments class for DuplicateFileTool.
 */
export class DuplicateFileArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to duplicate."),
        name: z.string().min(1).max(250).optional().describe("Optional name of the duplicated file."),
    };

    fileId!: string;
    name?: string;
}

/**
 * Arguments class for SearchFilesTool.
 */
export class SearchFilesArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team whose files are searched."),
        searchTerm: z.string().max(250).optional().describe("Optional text to search for in file names."),
    };

    teamId!: string;
    searchTerm?: string;
}

/**
 * Arguments class for SetFileSharedTool.
 */
export class SetFileSharedArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file whose shared flag is updated."),
        isShared: z.boolean().describe("Whether the file is marked as shared."),
    };

    fileId!: string;
    isShared!: boolean;
}

/**
 * Arguments class for GetFileSummaryTool.
 */
export class GetFileSummaryArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file whose summary is retrieved."),
    };

    fileId!: string;
}

/**
 * Arguments class for GetFileStatsTool.
 */
export class GetFileStatsArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file whose statistics are retrieved."),
    };

    fileId!: string;
}

/**
 * Arguments class for ListSharedFilesTool.
 */
export class ListSharedFilesArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team whose shared files are listed."),
    };

    teamId!: string;
}

/**
 * Arguments class for ListDeletedFilesTool.
 */
export class ListDeletedFilesArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team whose deleted files are listed."),
    };

    teamId!: string;
}

/**
 * Arguments class for RestoreFilesTool.
 */
export class RestoreFilesArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team that owns the files."),
        fileIds: z.array(z.string().min(1)).min(1).describe("Identifiers of the files to restore."),
    };

    teamId!: string;
    fileIds!: string[];
}

/**
 * Arguments class for PermanentlyDeleteFilesTool.
 */
export class PermanentlyDeleteFilesArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team that owns the files."),
        fileIds: z.array(z.string().min(1)).min(1).describe("Identifiers of the files to delete permanently."),
    };

    teamId!: string;
    fileIds!: string[];
}

/**
 * Tool for retrieving a file by its identifier.
 */
export class GetFileTool extends PenpotApiTool<GetFileArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GetFileArgs.schema);
    }

    public getToolName(): string {
        return "get_file";
    }

    public getToolDescription(): string {
        return "Retrieves a Penpot file by its identifier.";
    }

    protected async executeCore(args: GetFileArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-file", {
            id: args.fileId,
            features: args.features,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for creating a file in a project.
 */
export class CreateFileTool extends PenpotApiTool<CreateFileArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateFileArgs.schema);
    }

    public getToolName(): string {
        return "create_file";
    }

    public getToolDescription(): string {
        return "Creates a new file in a project.";
    }

    protected async executeCore(args: CreateFileArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("create-file", {
            projectId: args.projectId,
            name: args.name,
            isShared: args.isShared,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for renaming a file.
 */
export class RenameFileTool extends PenpotApiTool<RenameFileArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, RenameFileArgs.schema);
    }

    public getToolName(): string {
        return "rename_file";
    }

    public getToolDescription(): string {
        return "Renames a file.";
    }

    protected async executeCore(args: RenameFileArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("rename-file", {
            id: args.fileId,
            name: args.name,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for deleting a file.
 */
export class DeleteFileTool extends PenpotApiTool<DeleteFileArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DeleteFileArgs.schema);
    }

    public getToolName(): string {
        return "delete_file";
    }

    public getToolDescription(): string {
        return "Deletes a file.";
    }

    protected async executeCore(args: DeleteFileArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("delete-file", { id: args.fileId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for duplicating a file in the same team.
 */
export class DuplicateFileTool extends PenpotApiTool<DuplicateFileArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DuplicateFileArgs.schema);
    }

    public getToolName(): string {
        return "duplicate_file";
    }

    public getToolDescription(): string {
        return "Duplicates a file in the same team.";
    }

    protected async executeCore(args: DuplicateFileArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("duplicate-file", {
            fileId: args.fileId,
            name: args.name,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for updating the shared flag of a file.
 */
export class SetFileSharedTool extends PenpotApiTool<SetFileSharedArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, SetFileSharedArgs.schema);
    }

    public getToolName(): string {
        return "set_file_shared";
    }

    public getToolDescription(): string {
        return "Marks a file as shared or unshared.";
    }

    protected async executeCore(args: SetFileSharedArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("set-file-shared", {
            id: args.fileId,
            isShared: args.isShared,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for retrieving a file summary by its identifier.
 */
export class GetFileSummaryTool extends PenpotApiTool<GetFileSummaryArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GetFileSummaryArgs.schema);
    }

    public getToolName(): string {
        return "get_file_summary";
    }

    public getToolDescription(): string {
        return "Retrieves the library summary of a Penpot file.";
    }

    protected async executeCore(args: GetFileSummaryArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-file-summary", { id: args.fileId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for retrieving aggregate statistics of a file.
 */
export class GetFileStatsTool extends PenpotApiTool<GetFileStatsArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GetFileStatsArgs.schema);
    }

    public getToolName(): string {
        return "get_file_stats";
    }

    public getToolDescription(): string {
        return "Retrieves aggregate statistics for a Penpot file.";
    }

    protected async executeCore(args: GetFileStatsArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-file-stats", { id: args.fileId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for listing the shared files in a team.
 */
export class ListSharedFilesTool extends PenpotApiTool<ListSharedFilesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListSharedFilesArgs.schema);
    }

    public getToolName(): string {
        return "list_shared_files";
    }

    public getToolDescription(): string {
        return "Lists the shared files in a team.";
    }

    protected async executeCore(args: ListSharedFilesArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-team-shared-files", { teamId: args.teamId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for listing the deleted files in a team.
 */
export class ListDeletedFilesTool extends PenpotApiTool<ListDeletedFilesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListDeletedFilesArgs.schema);
    }

    public getToolName(): string {
        return "list_deleted_files";
    }

    public getToolDescription(): string {
        return "Lists the files marked for deletion in a team.";
    }

    protected async executeCore(args: ListDeletedFilesArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-team-deleted-files", { teamId: args.teamId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for restoring deleted files in a team.
 */
export class RestoreFilesTool extends PenpotApiTool<RestoreFilesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, RestoreFilesArgs.schema);
    }

    public getToolName(): string {
        return "restore_files";
    }

    public getToolDescription(): string {
        return "Restores deleted files in a team.";
    }

    protected async executeCore(args: RestoreFilesArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("restore-deleted-team-files", {
            teamId: args.teamId,
            ids: args.fileIds,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for permanently deleting files in a team.
 */
export class PermanentlyDeleteFilesTool extends PenpotApiTool<PermanentlyDeleteFilesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, PermanentlyDeleteFilesArgs.schema);
    }

    public getToolName(): string {
        return "permanently_delete_files";
    }

    public getToolDescription(): string {
        return "Permanently deletes files in a team.";
    }

    protected async executeCore(args: PermanentlyDeleteFilesArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("permanently-delete-team-files", {
            teamId: args.teamId,
            ids: args.fileIds,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for searching files in a team.
 */
export class SearchFilesTool extends PenpotApiTool<SearchFilesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, SearchFilesArgs.schema);
    }

    public getToolName(): string {
        return "search_files";
    }

    public getToolDescription(): string {
        return "Searches files in a team by name.";
    }

    protected async executeCore(args: SearchFilesArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("search-files", {
            teamId: args.teamId,
            searchTerm: args.searchTerm,
        });
        return this.jsonResponse(result);
    }
}
