import { z } from "zod";
import type { ToolResponse } from "../ToolResponse";
import { PenpotApiTool } from "./PenpotApiTool";
import type { PenpotMcpServer } from "../PenpotMcpServer";
import {
    auditDesignFile,
    buildDesignQualityRubric,
    type QualityProfile,
} from "./DesignQualityAudit";

/**
 * Arguments class for AuditDesignQualityTool.
 */
export class AuditDesignQualityArgs {
    static schema = {
        fileId: z.string().min(1).describe("Identifier of the Penpot file to audit."),
        pageId: z.string().min(1).optional().describe("Optional page identifier to restrict the audit."),
        profile: z
            .enum(["excellent", "standard", "design-system"])
            .optional()
            .describe("Gate profile. Defaults to excellent (score >= 92, zero P0/P1, at most 3 P2)."),
        minScore: z.number().min(0).max(100).optional().describe("Optional score threshold override."),
        maxFindings: z.number().int().min(0).max(5000).optional().describe("Maximum findings returned (default 100)."),
        includePassing: z.boolean().optional().describe("Include rules with zero findings in the rule summary."),
    };

    fileId!: string;
    pageId?: string;
    profile?: QualityProfile;
    minScore?: number;
    maxFindings?: number;
    includePassing?: boolean;
}

/**
 * Tool that runs the deterministic Minimum Quality Gate over a Penpot file.
 */
export class AuditDesignQualityTool extends PenpotApiTool<AuditDesignQualityArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, AuditDesignQualityArgs.schema);
    }

    public getToolName(): string {
        return "audit_design_quality";
    }

    public getToolDescription(): string {
        return [
            "Runs the Minimum Quality Gate over a Penpot file and returns a scored, rule-by-rule report.",
            "Use it after every design batch; fix all P0/P1 findings and re-run until the gate returns disposition=ship.",
        ].join(" ");
    }

    protected async executeCore(args: AuditDesignQualityArgs): Promise<ToolResponse> {
        const file = await this.callPenpot<unknown>("get-file", { id: args.fileId });
        const report = auditDesignFile(file, {
            pageId: args.pageId,
            profile: args.profile ?? "excellent",
            minScore: args.minScore,
            maxFindings: args.maxFindings ?? 100,
            includePassing: args.includePassing ?? false,
        });
        return this.jsonResponse(report);
    }
}

/**
 * Arguments class for GetDesignQualityRubricTool.
 */
export class GetDesignQualityRubricArgs {
    static schema = {};
}

/**
 * Tool that returns the gate rubric, workflow and rule catalogue.
 */
export class GetDesignQualityRubricTool extends PenpotApiTool<GetDesignQualityRubricArgs> {
    constructor(mcpServer: PenpotMcpServer) {
        super(mcpServer, GetDesignQualityRubricArgs.schema);
    }

    public getToolName(): string {
        return "get_design_quality_rubric";
    }

    public getToolDescription(): string {
        return "Returns the Minimum Quality Gate rubric, scoring model, review passes, and deterministic rule catalogue.";
    }

    protected async executeCore(_args: GetDesignQualityRubricArgs): Promise<ToolResponse> {
        return this.jsonResponse(buildDesignQualityRubric());
    }
}
