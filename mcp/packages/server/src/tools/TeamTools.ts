import { z } from "zod";
import { EmptyToolArgs } from "../Tool";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";

const teamRoleSchema = z.enum(["owner", "admin", "editor", "viewer"]);

/**
 * Arguments class for CreateTeamTool.
 */
export class CreateTeamArgs {
    static schema = {
        name: z.string().min(1).max(250).describe("Name of the new team."),
    };

    name!: string;
}

/**
 * Arguments class for UpdateTeamTool.
 */
export class UpdateTeamArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team to rename."),
        name: z.string().min(1).max(250).describe("New name of the team."),
    };

    teamId!: string;
    name!: string;
}

/**
 * Arguments class for DeleteTeamTool.
 */
export class DeleteTeamArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team to delete."),
    };

    teamId!: string;
}

/**
 * Arguments class for ListTeamMembersTool.
 */
export class ListTeamMembersArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team whose members are listed."),
    };

    teamId!: string;
}

/**
 * Arguments class for UpdateMemberRoleTool.
 */
export class UpdateMemberRoleArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team that contains the member."),
        memberId: z.string().min(1).describe("Identifier of the team member."),
        role: teamRoleSchema.describe("New role of the member."),
    };

    teamId!: string;
    memberId!: string;
    role!: z.infer<typeof teamRoleSchema>;
}

/**
 * Arguments class for RemoveMemberTool.
 */
export class RemoveMemberArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team that contains the member."),
        memberId: z.string().min(1).describe("Identifier of the member to remove."),
    };

    teamId!: string;
    memberId!: string;
}

/**
 * Arguments class for InviteMembersTool.
 */
export class InviteMembersArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team to invite members to."),
        emails: z.array(z.string().min(1)).min(1).describe("Email addresses of the people to invite."),
        role: teamRoleSchema.describe("Role granted to the invited members."),
    };

    teamId!: string;
    emails!: string[];
    role!: z.infer<typeof teamRoleSchema>;
}

/**
 * Arguments class for ListInvitationsTool.
 */
export class ListInvitationsArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team whose invitations are listed."),
    };

    teamId!: string;
}

/**
 * Arguments class for DeleteInvitationTool.
 */
export class DeleteInvitationArgs {
    static schema = {
        teamId: z.string().min(1).describe("Identifier of the team that owns the invitation."),
        email: z.string().min(1).describe("Email address of the invitation to delete."),
    };

    teamId!: string;
    email!: string;
}

/**
 * Tool for listing the teams available to the authenticated user.
 */
export class ListTeamsTool extends PenpotApiTool<EmptyToolArgs> {
    /**
     * Creates a new ListTeams tool instance.
     *
     * @param mcpServer - The MCP server instance
     */
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, EmptyToolArgs.schema);
    }

    public getToolName(): string {
        return "list_teams";
    }

    public getToolDescription(): string {
        return "Lists the teams available to the authenticated user.";
    }

    protected async executeCore(_args: EmptyToolArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-teams");
        return this.jsonResponse(result);
    }
}

/**
 * Tool for creating a new team.
 */
export class CreateTeamTool extends PenpotApiTool<CreateTeamArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, CreateTeamArgs.schema);
    }

    public getToolName(): string {
        return "create_team";
    }

    public getToolDescription(): string {
        return "Creates a new team owned by the authenticated user.";
    }

    protected async executeCore(args: CreateTeamArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("create-team", { name: args.name });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for renaming a team.
 */
export class UpdateTeamTool extends PenpotApiTool<UpdateTeamArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, UpdateTeamArgs.schema);
    }

    public getToolName(): string {
        return "update_team";
    }

    public getToolDescription(): string {
        return "Renames a team.";
    }

    protected async executeCore(args: UpdateTeamArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("update-team", {
            id: args.teamId,
            name: args.name,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for deleting a team.
 */
export class DeleteTeamTool extends PenpotApiTool<DeleteTeamArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DeleteTeamArgs.schema);
    }

    public getToolName(): string {
        return "delete_team";
    }

    public getToolDescription(): string {
        return "Deletes a team.";
    }

    protected async executeCore(args: DeleteTeamArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("delete-team", { id: args.teamId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for listing the members of a team.
 */
export class ListTeamMembersTool extends PenpotApiTool<ListTeamMembersArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListTeamMembersArgs.schema);
    }

    public getToolName(): string {
        return "list_team_members";
    }

    public getToolDescription(): string {
        return "Lists the members of a team with their roles.";
    }

    protected async executeCore(args: ListTeamMembersArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-team-users", { teamId: args.teamId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for changing the role of a team member.
 */
export class UpdateMemberRoleTool extends PenpotApiTool<UpdateMemberRoleArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, UpdateMemberRoleArgs.schema);
    }

    public getToolName(): string {
        return "update_member_role";
    }

    public getToolDescription(): string {
        return "Changes the role of a team member.";
    }

    protected async executeCore(args: UpdateMemberRoleArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("update-team-member-role", {
            teamId: args.teamId,
            memberId: args.memberId,
            role: args.role,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for removing a member from a team.
 */
export class RemoveMemberTool extends PenpotApiTool<RemoveMemberArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, RemoveMemberArgs.schema);
    }

    public getToolName(): string {
        return "remove_member";
    }

    public getToolDescription(): string {
        return "Removes a member from a team.";
    }

    protected async executeCore(args: RemoveMemberArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("delete-team-member", {
            teamId: args.teamId,
            memberId: args.memberId,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for inviting people to a team.
 */
export class InviteMembersTool extends PenpotApiTool<InviteMembersArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, InviteMembersArgs.schema);
    }

    public getToolName(): string {
        return "invite_members";
    }

    public getToolDescription(): string {
        return "Invites people to a team by email with a shared role.";
    }

    protected async executeCore(args: InviteMembersArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("create-team-invitations", {
            teamId: args.teamId,
            emails: args.emails,
            role: args.role,
        });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for listing the pending invitations of a team.
 */
export class ListInvitationsTool extends PenpotApiTool<ListInvitationsArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, ListInvitationsArgs.schema);
    }

    public getToolName(): string {
        return "list_invitations";
    }

    public getToolDescription(): string {
        return "Lists the pending invitations of a team.";
    }

    protected async executeCore(args: ListInvitationsArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("get-team-invitations", { teamId: args.teamId });
        return this.jsonResponse(result);
    }
}

/**
 * Tool for deleting a pending team invitation.
 */
export class DeleteInvitationTool extends PenpotApiTool<DeleteInvitationArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, DeleteInvitationArgs.schema);
    }

    public getToolName(): string {
        return "delete_invitation";
    }

    public getToolDescription(): string {
        return "Deletes a pending invitation from a team.";
    }

    protected async executeCore(args: DeleteInvitationArgs): Promise<ToolResponse> {
        const result = await this.callPenpot<unknown>("delete-team-invitation", {
            teamId: args.teamId,
            email: args.email,
        });
        return this.jsonResponse(result);
    }
}
