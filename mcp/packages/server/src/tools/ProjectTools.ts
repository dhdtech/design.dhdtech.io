import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Arguments class for ListProjectsTool.
 */
export class ListProjectsArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team whose projects are listed."),
    };

    teamId!: string;
}

/**
 * Arguments class for ListFilesTool.
 */
export class ListFilesArgs {
    static schema = {
        projectId: z.string().min(1).describe("Identifier of the project whose files are listed."),
    };

    projectId!: string;
}

/**
 * Arguments class for PinProjectTool.
 */
export class PinProjectArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team that owns the project."),
        projectId: z.string().min(1).describe("Identifier of the project to pin or unpin."),
        isPinned: z.boolean().describe("Whether the project is pinned."),
    };

    teamId!: string;
    projectId!: string;
    isPinned!: boolean;
}

/**
 * Arguments class for CreateProjectTool.
 */
export class CreateProjectArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team that owns the new project."),
        name: z.string().min(1).max(250).describe("Name of the new project."),
    };

    teamId!: string;
    name!: string;
}

/**
 * Arguments class for RenameProjectTool.
 */
export class RenameProjectArgs {
    static schema = {
        projectId: z.string().min(1).describe("Identifier of the project to rename."),
        name: z.string().min(1).max(250).describe("New name of the project."),
    };

    projectId!: string;
    name!: string;
}

/**
 * Arguments class for DeleteProjectTool.
 */
export class DeleteProjectArgs {
    static schema = {
        projectId: z.string().min(1).describe("Identifier of the project to delete."),
    };

    projectId!: string;
}

/**
 * Tool for listing the projects in a team.
 */
export class ListProjectsTool extends PenpotApiTool<ListProjectsArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListProjectsArgs.schema);
    }

    public getToolName(): string {
        return "list_projects";
    }

    public getToolDescription(): string {
        return "Lists the projects in a team.";
    }

    protected async executeCore(args: ListProjectsArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-projects", { teamId: args.teamId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for listing the files in a project.
 */
export class ListFilesTool extends PenpotApiTool<ListFilesArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListFilesArgs.schema);
    }

    public getToolName(): string {
        return "list_files";
    }

    public getToolDescription(): string {
        return "Lists the files in a project.";
    }

    protected async executeCore(args: ListFilesArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-project-files", { projectId: args.projectId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for pinning or unpinning a project for the current user.
 */
export class PinProjectTool extends PenpotApiTool<PinProjectArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, PinProjectArgs.schema);
    }

    public getToolName(): string {
        return "pin_project";
    }

    public getToolDescription(): string {
        return "Pins or unpins a project for the current user.";
    }

    protected async executeCore(args: PinProjectArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("update-project-pin", {
            teamId: args.teamId,
            id: args.projectId,
            isPinned: args.isPinned,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for creating a project in a team.
 */
export class CreateProjectTool extends PenpotApiTool<CreateProjectArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateProjectArgs.schema);
    }

    public getToolName(): string {
        return "create_project";
    }

    public getToolDescription(): string {
        return "Creates a new project in a team.";
    }

    protected async executeCore(args: CreateProjectArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("create-project", {
            teamId: args.teamId,
            name: args.name,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for renaming a project.
 */
export class RenameProjectTool extends PenpotApiTool<RenameProjectArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, RenameProjectArgs.schema);
    }

    public getToolName(): string {
        return "rename_project";
    }

    public getToolDescription(): string {
        return "Renames a project.";
    }

    protected async executeCore(args: RenameProjectArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("rename-project", {
            id: args.projectId,
            name: args.name,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for deleting a project.
 */
export class DeleteProjectTool extends PenpotApiTool<DeleteProjectArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DeleteProjectArgs.schema);
    }

    public getToolName(): string {
        return "delete_project";
    }

    public getToolDescription(): string {
        return "Deletes a project.";
    }

    protected async executeCore(args: DeleteProjectArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("delete-project", { id: args.projectId });
        return this.jsonResponse(result);
    }
}
