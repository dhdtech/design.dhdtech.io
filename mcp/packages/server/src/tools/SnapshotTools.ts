import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

/**
 * Arguments class for ListSnapshotsTool.
 */
export class ListSnapshotsArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file whose snapshots are listed."),
    };

    fileId!: string;
}

/**
 * Arguments class for CreateSnapshotTool.
 */
export class CreateSnapshotArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to snapshot."),
        label: z.string().min(1).optional().describe("Optional label describing the snapshot."),
    };

    fileId!: string;
    label?: string;
}

/**
 * Arguments class for RestoreSnapshotTool.
 */
export class RestoreSnapshotArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the file to restore."),
        snapshotId: z.string().min(1).describe("Identifier of the snapshot to restore."),
    };

    fileId!: string;
    snapshotId!: string;
}

/**
 * Arguments class for RenameSnapshotTool.
 */
export class RenameSnapshotArgs {
    static schema = {
        snapshotId: z.string().min(1).describe("Identifier of the snapshot to rename."),
        label: z.string().min(1).describe("New label for the snapshot."),
    };

    snapshotId!: string;
    label!: string;
}

/**
 * Arguments class for DeleteSnapshotTool.
 */
export class DeleteSnapshotArgs {
    static schema = {
        snapshotId: z.string().min(1).describe("Identifier of the snapshot to delete."),
    };

    snapshotId!: string;
}

/**
 * Arguments class for LockSnapshotTool.
 */
export class LockSnapshotArgs {
    static schema = {
        snapshotId: z.string().min(1).describe("Identifier of the snapshot to lock."),
    };

    snapshotId!: string;
}

/**
 * Arguments class for UnlockSnapshotTool.
 */
export class UnlockSnapshotArgs {
    static schema = {
        snapshotId: z.string().min(1).describe("Identifier of the snapshot to unlock."),
    };

    snapshotId!: string;
}

/**
 * Tool for listing the snapshots of a file.
 */
export class ListSnapshotsTool extends PenpotApiTool<ListSnapshotsArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListSnapshotsArgs.schema);
    }

    public getToolName(): string {
        return "list_snapshots";
    }

    public getToolDescription(): string {
        return "Lists the snapshots of a Penpot file.";
    }

    protected async executeCore(args: ListSnapshotsArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-file-snapshots", { fileId: args.fileId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for creating a snapshot of a file.
 */
export class CreateSnapshotTool extends PenpotApiTool<CreateSnapshotArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateSnapshotArgs.schema);
    }

    public getToolName(): string {
        return "create_snapshot";
    }

    public getToolDescription(): string {
        return "Creates a snapshot of a Penpot file.";
    }

    protected async executeCore(args: CreateSnapshotArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("create-file-snapshot", {
            fileId: args.fileId,
            label: args.label,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for restoring a file to a snapshot.
 */
export class RestoreSnapshotTool extends PenpotApiTool<RestoreSnapshotArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, RestoreSnapshotArgs.schema);
    }

    public getToolName(): string {
        return "restore_snapshot";
    }

    public getToolDescription(): string {
        return "Restores a Penpot file to a previous snapshot.";
    }

    protected async executeCore(args: RestoreSnapshotArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("restore-file-snapshot", {
            fileId: args.fileId,
            id: args.snapshotId,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for renaming a snapshot.
 */
export class RenameSnapshotTool extends PenpotApiTool<RenameSnapshotArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, RenameSnapshotArgs.schema);
    }

    public getToolName(): string {
        return "rename_snapshot";
    }

    public getToolDescription(): string {
        return "Renames a file snapshot.";
    }

    protected async executeCore(args: RenameSnapshotArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("update-file-snapshot", {
            id: args.snapshotId,
            label: args.label,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for deleting a snapshot.
 */
export class DeleteSnapshotTool extends PenpotApiTool<DeleteSnapshotArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DeleteSnapshotArgs.schema);
    }

    public getToolName(): string {
        return "delete_snapshot";
    }

    public getToolDescription(): string {
        return "Deletes a file snapshot.";
    }

    protected async executeCore(args: DeleteSnapshotArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("delete-file-snapshot", { id: args.snapshotId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for locking a snapshot.
 */
export class LockSnapshotTool extends PenpotApiTool<LockSnapshotArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, LockSnapshotArgs.schema);
    }

    public getToolName(): string {
        return "lock_snapshot";
    }

    public getToolDescription(): string {
        return "Locks a file snapshot to prevent it from expiring.";
    }

    protected async executeCore(args: LockSnapshotArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("lock-file-snapshot", { id: args.snapshotId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for unlocking a snapshot.
 */
export class UnlockSnapshotTool extends PenpotApiTool<UnlockSnapshotArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, UnlockSnapshotArgs.schema);
    }

    public getToolName(): string {
        return "unlock_snapshot";
    }

    public getToolDescription(): string {
        return "Unlocks a file snapshot.";
    }

    protected async executeCore(args: UnlockSnapshotArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("unlock-file-snapshot", { id: args.snapshotId });
        return this.jsonResponse(result);
    }
}
