type Severity = "P0" | "P1" | "P2" | "P3";
type QualityProfile = "excellent" | "standard" | "design-system";

interface Finding {
    ruleId: string;
    category: string;
    severity: Severity;
    title: string;
    message: string;
    pageId?: string;
    pageName?: string;
    shapeId?: string;
    shapeName?: string;
    bounds?: { x: number; y: number; width: number; height: number };
    evidence?: Record<string, unknown>;
    fix?: string;
}

interface AuditOptions {
    pageId?: string;
    profile: QualityProfile;
    minScore?: number;
    maxFindings: number;
    includePassing: boolean;
}

interface RuleDefinition {
    id: string;
    category: string;
    severity: Severity;
    title: string;
    standard: string;
    check: string;
    fix: string;
}

/**
 * The gate's rule catalogue. The rubric is intentionally explicit so a caller
 * can reason about every score deduction and fix the underlying shape data.
 */
export const DESIGN_QUALITY_RULES: RuleDefinition[] = [
    {
        id: "placeholder_content",
        category: "content",
        severity: "P0",
        title: "Placeholder copy",
        standard: "Content truth (Impeccable truth pass)",
        check: "Text contains lorem ipsum, TODO, TBD, or an unfilled template marker.",
        fix: "Replace placeholder copy with final, specific product copy.",
    },
    {
        id: "empty_text_shape",
        category: "content",
        severity: "P1",
        title: "Empty text shape",
        standard: "Design-system completeness",
        check: "A text shape has no visible characters or no position-data.",
        fix: "Remove the empty text or add real content and regenerate text position-data.",
    },
    {
        id: "missing_button_label",
        category: "components",
        severity: "P1",
        title: "Button without label",
        standard: "WCAG 2.2 AA / UI UX Pro Max",
        check: "A button/CTA-like container has no visible text label.",
        fix: "Add a clear label inside the button container.",
    },
    {
        id: "text_contrast_fail",
        category: "accessibility",
        severity: "P1",
        title: "Insufficient text contrast",
        standard: "WCAG 2.2 AA",
        check: "Normal text below 4.5:1 or large text below 3:1 against the nearest filled backdrop.",
        fix: "Raise foreground/background contrast while preserving the palette hierarchy.",
    },
    {
        id: "text_contrast_critical",
        category: "accessibility",
        severity: "P0",
        title: "Severely unreadable text contrast",
        standard: "WCAG 2.2 AA",
        check: "Text contrast is below 3:1 for any text size.",
        fix: "Change the text fill or its backdrop before shipping.",
    },
    {
        id: "button_label_off_center",
        category: "layout",
        severity: "P1",
        title: "Button label off center",
        standard: "UI craft / visual alignment",
        check: "A single button label's visual center differs from its container center by more than 2.5px.",
        fix: "Set the label box to a tight measured line box centered on the container, or update align/vertical-align and regenerate position-data.",
    },
    {
        id: "button_touch_target",
        category: "accessibility",
        severity: "P2",
        title: "Button below minimum touch height",
        standard: "Apple HIG 44pt / Material 48dp",
        check: "A desktop button or CTA frame is shorter than 40px.",
        fix: "Increase the interactive target to at least 40px on desktop and 44px on touch layouts.",
    },
    {
        id: "text_clipped",
        category: "layout",
        severity: "P1",
        title: "Text clipped by its box",
        standard: "Impeccable craft floor",
        check: "Laid-out text lines extend beyond the text shape height or width.",
        fix: "Resize the text box or reduce copy/line count so every line fits.",
    },
    {
        id: "text_overlap",
        category: "layout",
        severity: "P2",
        title: "Text collisions",
        standard: "Visual hierarchy / layout hygiene",
        check: "Two text shapes overlap by more than 18% of the smaller text area.",
        fix: "Move or resize the colliding text shapes so each label has clear space.",
    },
    {
        id: "empty_section",
        category: "content",
        severity: "P1",
        title: "Empty frame or section",
        standard: "Design-system completeness",
        check: "A non-root frame has no children and no meaningful fill content.",
        fix: "Populate the frame with content or remove it.",
    },
    {
        id: "out_of_bounds_shape",
        category: "layout",
        severity: "P2",
        title: "Shape outside its page frame",
        standard: "Responsive layout hygiene",
        check: "A child shape extends more than 12px outside its containing page frame.",
        fix: "Reposition or resize the shape inside the artboard.",
    },
    {
        id: "off_grid_layout",
        category: "layout",
        severity: "P3",
        title: "Off-grid frame geometry",
        standard: "8pt spacing system (Material / UI UX Pro Max)",
        check: "More than 25% of frames use non-4px coordinates or sizes.",
        fix: "Snap container coordinates and sizes to the spacing scale.",
    },
    {
        id: "font_fallback",
        category: "typography",
        severity: "P1",
        title: "Font fallback or missing font id",
        standard: "Typography system",
        check: "Text has no font id, uses a mismatched family, or introduces an undeclared family.",
        fix: "Use one of the file's declared typography families and keep font-id/family consistent.",
    },
    {
        id: "tiny_body_font",
        category: "typography",
        severity: "P2",
        title: "Tiny text",
        standard: "UI UX Pro Max / mobile readability",
        check: "Body text is smaller than 12px, or any text is smaller than 11px.",
        fix: "Use at least 12px for captions and 16px for body copy.",
    },
    {
        id: "line_height_tight",
        category: "typography",
        severity: "P2",
        title: "Tight line height",
        standard: "UI UX Pro Max typography",
        check: "Body text uses a unitless line height below 1.15 or a fixed line height below 1.15x font-size.",
        fix: "Raise line height to at least 1.3 for multi-line copy and 1.2 for single-line labels.",
    },
    {
        id: "line_length_excess",
        category: "typography",
        severity: "P2",
        title: "Overlong text line",
        standard: "UI UX Pro Max line-length control",
        check: "A laid-out line exceeds roughly 95 characters at its font size.",
        fix: "Narrow the text box or split the line so readability stays in the 45–75 character range.",
    },
    {
        id: "type_scale_noise",
        category: "typography",
        severity: "P2",
        title: "Too many arbitrary type sizes",
        standard: "Type scale discipline",
        check: "A page uses more than 12 distinct font sizes.",
        fix: "Consolidate onto a small, intentional type scale.",
    },
    {
        id: "color_drift",
        category: "color",
        severity: "P2",
        title: "Uncontrolled raw color count",
        standard: "Color discipline / semantic tokens",
        check: "The file uses more than 24 distinct solid fill colors without corresponding token discipline.",
        fix: "Consolidate colors onto the palette and bind them to semantic tokens.",
    },
    {
        id: "missing_color_tokens",
        category: "color",
        severity: "P1",
        title: "Missing color tokens",
        standard: "Design-system completeness",
        check: "The file has no color token definitions in the design-system profile.",
        fix: "Define the palette as color tokens before composing pages.",
    },
    {
        id: "missing_typography_tokens",
        category: "typography",
        severity: "P2",
        title: "Missing typography tokens",
        standard: "Design-system completeness",
        check: "The file defines no typography tokens or typography library items.",
        fix: "Define a display/body/label typography scale.",
    },
    {
        id: "missing_components",
        category: "components",
        severity: "P1",
        title: "No reusable components",
        standard: "Atomic design / design-system completeness",
        check: "The file has no component definitions in the design-system profile.",
        fix: "Create reusable atoms/molecules/organisms as components before producing pages.",
    },
    {
        id: "component_naming",
        category: "components",
        severity: "P3",
        title: "Unstructured component naming",
        standard: "Design-system naming",
        check: "Component names do not use a tier prefix such as Atoms / Molecules / Organisms.",
        fix: "Rename components to the system's tier/name convention.",
    },
    {
        id: "button_style_drift",
        category: "components",
        severity: "P3",
        title: "Button style drift on page",
        standard: "Component consistency",
        check: "A page mixes more than 4 distinct button fill/height combinations.",
        fix: "Use shared button variants instead of one-off containers.",
    },
    {
        id: "missing_page_heading",
        category: "content",
        severity: "P2",
        title: "Page lacks a heading",
        standard: "Information hierarchy",
        check: "A content page has no text shape larger than 24px.",
        fix: "Add a clear page title/hero heading.",
    },
    {
        id: "duplicate_page_name",
        category: "content",
        severity: "P2",
        title: "Duplicate page name",
        standard: "File organization",
        check: "Two pages share the same name.",
        fix: "Give each page a unique, navigable name.",
    },
];

const RULE_BY_ID = new Map(DESIGN_QUALITY_RULES.map((rule) => [rule.id, rule]));

const CATEGORY_WEIGHTS: Record<string, number> = {
    accessibility: 25,
    layout: 25,
    typography: 15,
    color: 10,
    components: 15,
    content: 10,
};

const SEVERITY_PENALTY: Record<Severity, number> = { P0: 80, P1: 25, P2: 8, P3: 3 };

const PROFILE_GATES: Record<QualityProfile, { minScore: number; maxP0: number; maxP1: number; maxP2: number }> = {
    excellent: { minScore: 92, maxP0: 0, maxP1: 0, maxP2: 3 },
    standard: { minScore: 85, maxP0: 0, maxP1: 0, maxP2: 10 },
    "design-system": { minScore: 92, maxP0: 0, maxP1: 0, maxP2: 3 },
};

const DESKTOP_BREAKPOINT_HINT = 1440;

function num(value: unknown, fallback = 0): number {
    if (typeof value === "number" && Number.isFinite(value)) return value;
    if (typeof value === "string") {
        const parsed = Number.parseFloat(value);
        if (Number.isFinite(parsed)) return parsed;
    }
    return fallback;
}

function obj(value: unknown): Record<string, unknown> {
    return value && typeof value === "object" && !Array.isArray(value)
        ? (value as Record<string, unknown>)
        : {};
}

function textNodes(content: unknown): Record<string, unknown>[] {
    const found: Record<string, unknown>[] = [];
    const walk = (node: unknown): void => {
        const record = obj(node);
        if (typeof record.text === "string") found.push(record);
        const children = Array.isArray(record.children) ? record.children : [];
        for (const child of children) walk(child);
    };
    walk(content);
    return found;
}

function paragraphNodes(content: unknown): Record<string, unknown>[] {
    const found: Record<string, unknown>[] = [];
    const walk = (node: unknown): void => {
        const record = obj(node);
        if (record.type === "paragraph") found.push(record);
        const children = Array.isArray(record.children) ? record.children : [];
        for (const child of children) walk(child);
    };
    walk(content);
    return found;
}

function shapeText(shape: Record<string, unknown>): string {
    return textNodes(shape.content)
        .map((node) => (typeof node.text === "string" ? node.text : ""))
        .join("")
        .trim();
}

function firstFill(fills: unknown): Record<string, unknown> | undefined {
    if (!Array.isArray(fills)) return undefined;
    return fills.map(obj).find((fill) => typeof fill["fill-color"] === "string" && !fill["fill-image"]);
}

function parseColor(value: unknown, alpha = 1): { r: number; g: number; b: number; a: number } | undefined {
    if (typeof value !== "string") return undefined;
    const raw = value.trim();
    const hex = raw.match(/^#([0-9a-f]{3,8})$/i);
    if (hex) {
        let h = hex[1];
        if (h.length === 3) h = h.split("").map((c) => c + c).join("");
        if (h.length === 6 || h.length === 8) {
            const r = Number.parseInt(h.slice(0, 2), 16) / 255;
            const g = Number.parseInt(h.slice(2, 4), 16) / 255;
            const b = Number.parseInt(h.slice(4, 6), 16) / 255;
            const a = h.length === 8 ? Number.parseInt(h.slice(6, 8), 16) / 255 : 1;
            return { r, g, b, a: a * alpha };
        }
    }
    const rgb = raw.match(/^rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)(?:\s*,\s*([\d.]+))?\s*\)$/i);
    if (rgb) {
        return {
            r: num(rgb[1]) / 255,
            g: num(rgb[2]) / 255,
            b: num(rgb[3]) / 255,
            a: (rgb[4] !== undefined ? num(rgb[4]) : 1) * alpha,
        };
    }
    return undefined;
}

function blend(fg: { r: number; g: number; b: number; a: number }, bg: { r: number; g: number; b: number; a: number }) {
    const a = fg.a + bg.a * (1 - fg.a);
    if (a <= 0) return { r: 0, g: 0, b: 0, a: 0 };
    return {
        r: (fg.r * fg.a + bg.r * bg.a * (1 - fg.a)) / a,
        g: (fg.g * fg.a + bg.g * bg.a * (1 - fg.a)) / a,
        b: (fg.b * fg.a + bg.b * bg.a * (1 - fg.a)) / a,
        a,
    };
}

function luminance(color: { r: number; g: number; b: number }): number {
    const linear = (channel: number) => {
        const c = Math.max(0, Math.min(1, channel));
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    };
    return 0.2126 * linear(color.r) + 0.7152 * linear(color.g) + 0.0722 * linear(color.b);
}

function contrastRatio(a: { r: number; g: number; b: number; a: number }, b: { r: number; g: number; b: number; a: number }): number {
    const opaqueA = blend(a, { r: 1, g: 1, b: 1, a: 1 });
    const opaqueB = blend(b, { r: 1, g: 1, b: 1, a: 1 });
    const la = luminance(opaqueA);
    const lb = luminance(opaqueB);
    const lighter = Math.max(la, lb);
    const darker = Math.min(la, lb);
    return (lighter + 0.05) / (darker + 0.05);
}

function isVisible(shape: Record<string, unknown>): boolean {
    return shape.hidden !== true && shape.opacity !== 0;
}

function findBackground(
    text: Record<string, unknown>,
    shapes: Record<string, unknown>[]
): Record<string, unknown> | undefined {
    const x = num(text.x);
    const y = num(text.y);
    const w = num(text.width);
    const h = num(text.height);
    const byId = new Map<string, Record<string, unknown>>();
    for (const shape of shapes) byId.set(String(shape.id ?? ""), shape);
    // Walk up to the nearest opaque ancestor: that is the surface the text sits on.
    // Overlapping graphics outside that ancestor are painted behind it and must
    // not be treated as the text backdrop.
    let ancestor: Record<string, unknown> | undefined;
    let cursor = byId.get(String(text["parent-id"] ?? ""));
    const guard = new Set<string>();
    while (cursor && !guard.has(String(cursor.id))) {
        guard.add(String(cursor.id));
        if (firstFill(cursor.fills)) {
            ancestor = cursor;
            break;
        }
        cursor = byId.get(String(cursor["parent-id"] ?? ""));
    }
    if (!ancestor) ancestor = shapes.find((shape) => String(shape.id) === "00000000-0000-0000-0000-000000000000");
    const ancestorId = ancestor ? String(ancestor.id) : undefined;
    const isInsideAncestor = (shape: Record<string, unknown>): boolean => {
        if (!ancestorId) return true;
        let current: Record<string, unknown> | undefined = shape;
        const seen = new Set<string>();
        while (current && !seen.has(String(current.id))) {
            const id = String(current.id ?? "");
            if (id === ancestorId) return true;
            seen.add(id);
            current = byId.get(String(current["parent-id"] ?? ""));
        }
        return false;
    };
    const candidates = shapes.filter((shape) => {
        if (shape.id === text.id || shape.type === "text" || !isVisible(shape)) return false;
        const fill = firstFill(shape.fills);
        if (!fill) return false;
        if (!isInsideAncestor(shape)) return false;
        const sx = num(shape.x);
        const sy = num(shape.y);
        const sw = num(shape.width);
        const sh = num(shape.height);
        if (sw <= 0 || sh <= 0) return false;
        const tol = 2;
        return x >= sx - tol && y >= sy - tol && x + w <= sx + sw + tol && y + h <= sy + sh + tol;
    });
    candidates.sort((a, b) => num(a.width) * num(a.height) - num(b.width) * num(b.height));
    return candidates[0] ?? ancestor;
}

function textStyle(shape: Record<string, unknown>) {
    const paragraphs = paragraphNodes(shape.content);
    const leaves = textNodes(shape.content);
    const paragraph = paragraphs[0] ?? {};
    const leaf = leaves[0] ?? {};
    // Paragraph alignment/line-height is authoritative; leaf nodes carry font attrs.
    const merged = { ...shape, ...leaf, ...paragraph };
    const fontSize = num(leaf["font-size"] ?? paragraph["font-size"] ?? shape["font-size"], 14);
    const rawLineHeight = merged["line-height"] ?? "1.2";
    const parsedLineHeight = num(rawLineHeight, 1.2);
    const lineHeightPx = parsedLineHeight > 5 ? parsedLineHeight : parsedLineHeight * fontSize;
    const fontWeight = num(leaf["font-weight"] ?? paragraph["font-weight"] ?? shape["font-weight"], 400);
    return {
        fontFamily: String(leaf["font-family"] ?? paragraph["font-family"] ?? shape["font-family"] ?? ""),
        fontId: String(leaf["font-id"] ?? paragraph["font-id"] ?? shape["font-id"] ?? ""),
        fontSize,
        fontWeight,
        lineHeightPx,
        align: String(paragraph["text-align"] ?? leaf["text-align"] ?? "left"),
        textTransform: String(merged["text-transform"] ?? "none"),
    };
}

function unionEntries(entries: Record<string, unknown>[]) {
    if (entries.length === 0) return undefined;
    let minX = Infinity;
    let maxX = -Infinity;
    let minY = Infinity;
    let maxY = -Infinity;
    for (const entry of entries) {
        const x = num(entry.x);
        const baseline = num(entry.y);
        const width = num(entry.width);
        const height = num(entry.height);
        minX = Math.min(minX, x);
        maxX = Math.max(maxX, x + width);
        minY = Math.min(minY, baseline - height);
        maxY = Math.max(maxY, baseline);
    }
    return { x: minX, y: minY, width: maxX - minX, height: maxY - minY };
}

function overlapArea(a: { x: number; y: number; width: number; height: number }, b: { x: number; y: number; width: number; height: number }) {
    const x = Math.max(0, Math.min(a.x + a.width, b.x + b.width) - Math.max(a.x, b.x));
    const y = Math.max(0, Math.min(a.y + a.height, b.y + b.height) - Math.max(a.y, b.y));
    return x * y;
}

function intersects(a: { x: number; y: number; width: number; height: number }, b: { x: number; y: number; width: number; height: number }) {
    return (
        a.x >= b.x &&
        a.y >= b.y &&
        a.x + a.width <= b.x + b.width &&
        a.y + a.height <= b.y + b.height
    );
}

function ruleSeverity(ruleId: string): Severity {
    return RULE_BY_ID.get(ruleId)?.severity ?? "P2";
}

function makeFinding(ruleId: string, message: string, context: Partial<Finding>, severityOverride?: Severity): Finding {
    const rule = RULE_BY_ID.get(ruleId);
    return {
        ruleId,
        category: rule?.category ?? "content",
        severity: severityOverride ?? ruleSeverity(ruleId),
        title: rule?.title ?? ruleId,
        message,
        ...context,
        fix: context.fix ?? rule?.fix,
    };
}

function pageMap(file: Record<string, unknown>): { pages: Record<string, unknown>[]; pagesIndex: Record<string, Record<string, unknown>> } {
    const data = obj(file.data);
    const rawPages = data.pages;
    const pagesIndexRaw = obj(data["pages-index"]);
    const pagesIndex: Record<string, Record<string, unknown>> = {};
    for (const [key, value] of Object.entries(pagesIndexRaw)) {
        pagesIndex[key] = obj(value);
    }
    const ids: string[] = Array.isArray(rawPages)
        ? rawPages.map((entry) => String(entry))
        : Object.keys(pagesIndex);
    const pages = ids
        .map((id) => ({ id, ...pagesIndex[id] }))
        .filter((page) => page.id && page.objects);
    return { pages, pagesIndex };
}

/**
 * Audits a normalized Penpot file object and returns a deterministic quality report.
 * Exported separately from the MCP tool so it can be unit tested without network access.
 */
export function auditDesignFile(fileInput: unknown, options: Partial<AuditOptions> = {}): Record<string, unknown> {
    const file = obj(fileInput);
    const data = obj(file.data);
    const profile: QualityProfile = options.profile ?? "excellent";
    const gate = PROFILE_GATES[profile] ?? PROFILE_GATES.excellent;
    const minScore = options.minScore ?? gate.minScore;
    const maxFindings = options.maxFindings ?? 100;
    const includePassing = options.includePassing ?? false;
    const { pages } = pageMap(file);
    const selectedPages = options.pageId ? pages.filter((page) => page.id === options.pageId) : pages;
    const findings: Finding[] = [];

    const declarations = new Set<string>();
    const typographies = data.typographies;
    if (Array.isArray(typographies)) {
        for (const typography of typographies) {
            const rec = obj(typography);
            const family = rec["font-family"] ?? rec["fontFamily"];
            if (typeof family === "string" && family.trim()) declarations.add(family.toLowerCase());
        }
    } else if (typographies && typeof typographies === "object") {
        for (const typography of Object.values(typographies)) {
            const rec = obj(typography);
            for (const value of Object.values(rec)) {
                if (typeof value === "string" && /sans|serif|mono|pro/i.test(value)) declarations.add(value.toLowerCase());
            }
        }
    }
    for (const builtIn of ["sourcesanspro", "source sans pro"]) declarations.add(builtIn);

    const tokensLib = obj(data["tokens-lib"]);
    const tokenSetsRaw = tokensLib.sets ?? tokensLib["sets"];
    let tokenCount = 0;
    let colorTokenCount = 0;
    const countToken = (token: unknown): void => {
        const rec = obj(token);
        if (!rec.type || rec.value === undefined) return;
        tokenCount += 1;
        if (String(rec.type).toLowerCase().includes("color")) colorTokenCount += 1;
    };
    const walkTokenMap = (value: unknown): void => {
        if (!value || typeof value !== "object") return;
        if (Array.isArray(value)) {
            // Transit maps arrive either as arrays of [name, token] pairs or as
            // arrays of token objects.
            if (value.length > 0 && Array.isArray(value[0])) {
                for (const pair of value) {
                    if (Array.isArray(pair)) {
                        if (pair.length === 2 && obj(pair[1]).type) {
                            countToken(pair[1]);
                        } else {
                            for (const item of pair) {
                                if (obj(item).type) countToken(item);
                                else walkTokenMap(item);
                            }
                        }
                    }
                }
            } else {
                for (const item of value) {
                    if (obj(item).type) countToken(item);
                    else walkTokenMap(item);
                }
            }
            return;
        }
        const rec = obj(value);
        if (rec.type && rec.value !== undefined) {
            countToken(rec);
            return;
        }
        for (const child of Object.values(rec)) walkTokenMap(child);
    };
    walkTokenMap(tokenSetsRaw);
    const hasColorTokens = colorTokenCount > 0;

    const components = obj(data.components);
    const componentList = Object.values(components);
    const hasComponents = componentList.length > 0;

    const allFills = new Set<string>();
    const globalFamilies = new Set<string>();
    const allPages = pages;
    const seenNames = new Map<string, number>();
    for (const page of allPages) {
        const name = String(page.name ?? "");
        seenNames.set(name, (seenNames.get(name) ?? 0) + 1);
    }
    for (const page of selectedPages) {
        const objects = obj(page.objects);
        const shapes = Object.values(objects).map(obj).filter(isVisible);
        const byId = new Map<string, Record<string, unknown>>(shapes.map((shape) => [String(shape.id), shape]));
        const pageId = String(page.id ?? "");
        const pageName = String(page.name ?? "");
        const textShapes = shapes.filter((shape) => shape.type === "text");
        const contentPage = /^[0-9]{2}\s+·/.test(pageName) && !/cover|brand overview|atoms|molecules|organisms|color|typography|spacing/i.test(pageName);

        for (const shape of shapes) {
            const fill = firstFill(shape.fills);
            if (fill && typeof fill["fill-color"] === "string") allFills.add(String(fill["fill-color"]).toUpperCase());
        }

        const pageFontSizes = new Set<number>();
        const buttonContainers: Record<string, unknown>[] = [];
        const textEntries: Array<{
            shape: Record<string, unknown>;
            rect: { x: number; y: number; width: number; height: number };
            text: string;
        }> = [];

        for (const shape of shapes) {
            const shapeId = String(shape.id ?? "");
            const shapeName = String(shape.name ?? "");
            const bounds = {
                x: num(shape.x),
                y: num(shape.y),
                width: num(shape.width),
                height: num(shape.height),
            };
            if (!shapeId || shapeId === "00000000-0000-0000-0000-000000000000") continue;

            if (shape.type === "frame" && !/^Root Frame$/i.test(shapeName)) {
                const children = Array.isArray(shape.shapes) ? shape.shapes : [];
                const isPageFrame = /^[0-9]{2}\s+·/.test(shapeName) || /—|Gallery/.test(shapeName);
                const hasVisibleContent = children.length > 0 || shapes.some((other) => {
                    if (other.id === shape.id || other.type === "frame" || !isVisible(other)) return false;
                    const ox = num(other.x);
                    const oy = num(other.y);
                    const ow = num(other.width);
                    const oh = num(other.height);
                    if (ow <= 0 || oh <= 0) return false;
                    const ox2 = ox + ow;
                    const oy2 = oy + oh;
                    return ox < bounds.x + bounds.width && ox2 > bounds.x && oy < bounds.y + bounds.height && oy2 > bounds.y;
                });
                if (!isPageFrame && !hasVisibleContent) {
                    findings.push(
                        makeFinding(
                            "empty_section",
                            `Frame "${shapeName}" has no children or overlapping content.`,
                            { pageId, pageName, shapeId, shapeName, bounds },
                            "P1"
                        )
                    );
                }
            }

            if (shape.type !== "text") {
                const name = shapeName.toLowerCase();
                if (
                    shape.type === "frame" &&
                    firstFill(shape.fills) &&
                    bounds.height <= 64 &&
                    bounds.width <= 420 &&
                    /(button|cta|btn|badge|pill|chip|label|selected)/.test(name) &&
                    !/checkbox|toggle|input|field/.test(name)
                ) {
                    buttonContainers.push(shape);
                }
                continue;
            }

            const text = shapeText(shape);
            const style = textStyle(shape);
            if (style.fontFamily) globalFamilies.add(style.fontFamily.toLowerCase());
            pageFontSizes.add(style.fontSize);

            if (!text) {
                findings.push(
                    makeFinding("empty_text_shape", `Text shape "${shapeName}" contains no characters.`, {
                        pageId,
                        pageName,
                        shapeId,
                        shapeName,
                        bounds,
                    })
                );
                continue;
            }

            if (/\b(lorem ipsum|todo|tbd|placeholder|sample text|replace me)\b/i.test(text)) {
                findings.push(
                    makeFinding("placeholder_content", `Text "${text.slice(0, 60)}" looks like placeholder copy.`, {
                        pageId,
                        pageName,
                        shapeId,
                        shapeName,
                        bounds,
                        evidence: { text },
                    }, "P0")
                );
            }

            const entries = Array.isArray(shape["position-data"]) ? shape["position-data"].map(obj) : [];
            if (entries.length === 0) {
                findings.push(
                    makeFinding("empty_text_shape", `Text "${text.slice(0, 40)}" has no position-data and will not render.`, {
                        pageId,
                        pageName,
                        shapeId,
                        shapeName,
                        bounds,
                    })
                );
            }

            const rect = unionEntries(entries) ?? bounds;
            textEntries.push({ shape, rect, text });

            if (entries.length > 0) {
                const last = entries[entries.length - 1];
                const first = entries[0];
                const linesHeight = num(last.y) - (num(first.y) - num(first.height));
                if (linesHeight > bounds.height + 4 || entries.length * style.lineHeightPx > bounds.height + Math.max(4, style.lineHeightPx * 0.75)) {
                    findings.push(
                        makeFinding("text_clipped", `Text "${text.slice(0, 40)}" needs ${Math.round(linesHeight)}px but its box is ${Math.round(bounds.height)}px high.`, {
                            pageId,
                            pageName,
                            shapeId,
                            shapeName,
                            bounds,
                            evidence: { lines: entries.length, linesHeight, boxHeight: bounds.height },
                        })
                    );
                }
                const overflowsX = entries.some(
                    (entry) => num(entry.x) < bounds.x - 4 || num(entry.x) + num(entry.width) > bounds.x + bounds.width + 4
                );
                const overflowsY = entries.some(
                    (entry) => num(entry.y) - num(entry.height) < bounds.y - 4 || num(entry.y) > bounds.y + bounds.height + 4
                );
                if (overflowsX || overflowsY) {
                    findings.push(
                        makeFinding("text_clipped", `Text "${text.slice(0, 40)}" overflows its shape bounds.`, {
                            pageId,
                            pageName,
                            shapeId,
                            shapeName,
                            bounds,
                            evidence: { overflowsX, overflowsY },
                        })
                    );
                }
            }

            if (style.fontFamily && style.fontId && style.fontFamily.toLowerCase() !== style.fontId.toLowerCase()) {
                findings.push(
                    makeFinding("font_fallback", `Text "${text.slice(0, 40)}" mixes font-family "${style.fontFamily}" with font-id "${style.fontId}".`, {
                        pageId,
                        pageName,
                        shapeId,
                        shapeName,
                        bounds,
                        evidence: { fontFamily: style.fontFamily, fontId: style.fontId },
                    })
                );
            } else if (style.fontFamily && declarations.size > 0 && !declarations.has(style.fontFamily.toLowerCase())) {
                findings.push(
                    makeFinding("font_fallback", `Text "${text.slice(0, 40)}" uses undeclared family "${style.fontFamily}".`, {
                        pageId,
                        pageName,
                        shapeId,
                        shapeName,
                        bounds,
                        evidence: { fontFamily: style.fontFamily, declared: Array.from(declarations) },
                    })
                );
            } else if (!style.fontId && !style.fontFamily) {
                findings.push(
                    makeFinding("font_fallback", `Text "${text.slice(0, 40)}" has no font identity.`, {
                        pageId,
                        pageName,
                        shapeId,
                        shapeName,
                        bounds,
                    })
                );
            }

            if (style.fontSize < 11 || (style.fontSize < 12 && text.length > 24)) {
                findings.push(
                    makeFinding("tiny_body_font", `Text "${text.slice(0, 40)}" is ${style.fontSize}px.`, {
                        pageId,
                        pageName,
                        shapeId,
                        shapeName,
                        bounds,
                        evidence: { fontSize: style.fontSize },
                    })
                );
            }

            const lineHeightRatio = style.lineHeightPx / Math.max(1, style.fontSize);
            if (text.length > 28 && lineHeightRatio < 1.15) {
                findings.push(
                    makeFinding("line_height_tight", `Text "${text.slice(0, 40)}" uses a ${lineHeightRatio.toFixed(2)} line-height ratio.`, {
                        pageId,
                        pageName,
                        shapeId,
                        shapeName,
                        bounds,
                        evidence: { lineHeightRatio },
                    })
                );
            }

            for (const entry of entries) {
                const approxChars = num(entry.width) / Math.max(1, style.fontSize * 0.52);
                if (approxChars > 95) {
                    findings.push(
                        makeFinding("line_length_excess", `Text line "${String(entry.text ?? text).slice(0, 40)}" is roughly ${Math.round(approxChars)} characters long.`, {
                            pageId,
                            pageName,
                            shapeId,
                            shapeName,
                            bounds,
                            evidence: { approxChars, lineWidth: entry.width, fontSize: style.fontSize },
                        })
                    );
                    break;
                }
            }

            const textFill = firstFill(entries[0]?.fills) ?? firstFill(shape.fills);
            const bgShape = findBackground(shape, shapes);
            const bgFill = bgShape ? firstFill(bgShape.fills) : undefined;
            const fgColor = textFill ? parseColor(textFill["fill-color"], num(textFill["fill-opacity"], 1) * num(shape.opacity, 1)) : undefined;
            const bgColor = bgFill ? parseColor(bgFill["fill-color"], num(bgFill["fill-opacity"], 1)) : { r: 1, g: 1, b: 1, a: 1 };
            if (fgColor && bgColor) {
                const ratio = contrastRatio(fgColor, bgColor);
                const large = style.fontSize >= 24 || (style.fontSize >= 18.66 && style.fontWeight >= 600);
                const threshold = large ? 3 : 4.5;
                if (ratio < 3) {
                    findings.push(
                        makeFinding("text_contrast_critical", `Text "${text.slice(0, 40)}" has ${ratio.toFixed(2)}:1 contrast.`, {
                            pageId,
                            pageName,
                            shapeId,
                            shapeName,
                            bounds,
                            evidence: { ratio: Number(ratio.toFixed(2)), threshold, fontSize: style.fontSize, large, backgroundShape: bgShape?.name },
                        }, "P0")
                    );
                } else if (ratio < threshold) {
                    findings.push(
                        makeFinding("text_contrast_fail", `Text "${text.slice(0, 40)}" has ${ratio.toFixed(2)}:1 contrast (needs ${threshold}:1).`, {
                            pageId,
                            pageName,
                            shapeId,
                            shapeName,
                            bounds,
                            evidence: { ratio: Number(ratio.toFixed(2)), threshold, fontSize: style.fontSize, large, backgroundShape: bgShape?.name },
                        }, ratio < 4.5 ? "P1" : "P2")
                    );
                }
            }
        }

        // Text collisions.
        for (let i = 0; i < textEntries.length; i += 1) {
            for (let j = i + 1; j < textEntries.length; j += 1) {
                const a = textEntries[i];
                const b = textEntries[j];
                if (!a || !b) continue;
                const overlap = overlapArea(a.rect, b.rect);
                const minArea = Math.min(a.rect.width * a.rect.height, b.rect.width * b.rect.height);
                if (minArea > 0 && overlap / minArea > 0.18 && overlap > 16) {
                    findings.push(
                        makeFinding("text_overlap", `"${a.text.slice(0, 28)}" overlaps "${b.text.slice(0, 28)}".`, {
                            pageId,
                            pageName,
                            shapeId: String(a.shape.id ?? ""),
                            shapeName: String(a.shape.name ?? ""),
                            bounds: a.rect,
                            evidence: {
                                otherShapeId: b.shape.id,
                                otherShapeName: b.shape.name,
                                overlapArea: Math.round(overlap),
                                overlapRatio: Number((overlap / minArea).toFixed(2)),
                            },
                        })
                    );
                }
            }
        }

        // Button label checks.
        const buttonStyles = new Set<string>();
        for (const container of buttonContainers) {
            const cid = String(container.id ?? "");
            const cname = String(container.name ?? "");
            const cbox = {
                x: num(container.x),
                y: num(container.y),
                width: num(container.width),
                height: num(container.height),
            };
            const fill = firstFill(container.fills);
            if (/(button|cta|btn)/.test(cname.toLowerCase())) {
                buttonStyles.add(`${fill?.["fill-color"] ?? "-"}|${Math.round(cbox.height)}|${Math.round(num(container["border-radius"], 0))}`);
            }
            const matches = textEntries.filter(({ shape, rect }) => {
                if (shape.id === container.id || !isVisible(shape)) return false;
                const isDescendant = shape["parent-id"] === container.id;
                if (isDescendant) return true;
                const center = { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2 };
                return center.x >= cbox.x && center.x <= cbox.x + cbox.width && center.y >= cbox.y && center.y <= cbox.y + cbox.height;
            });
            if (matches.length === 0) {
                findings.push(
                    makeFinding("missing_button_label", `Button-like frame "${cname}" has no visible label.`, {
                        pageId,
                        pageName,
                        shapeId: cid,
                        shapeName: cname,
                        bounds: cbox,
                    })
                );
                continue;
            }
            const labelled = matches.find((entry) => entry.text.length > 0);
            if (!labelled) continue;
            if (matches.length === 1) {
                const center = {
                    x: labelled.rect.x + labelled.rect.width / 2,
                    y: labelled.rect.y + labelled.rect.height / 2,
                };
                const containerCenter = { x: cbox.x + cbox.width / 2, y: cbox.y + cbox.height / 2 };
                const dx = center.x - containerCenter.x;
                const dy = center.y - containerCenter.y;
                if (Math.abs(dx) > 2.5 || Math.abs(dy) > 2.5) {
                    findings.push(
                        makeFinding("button_label_off_center", `Label "${labelled.text.slice(0, 32)}" sits ${dx.toFixed(1)}px horizontally and ${dy.toFixed(1)}px vertically off "${cname}" center.`, {
                            pageId,
                            pageName,
                            shapeId: String(labelled.shape.id ?? ""),
                            shapeName: String(labelled.shape.name ?? ""),
                            bounds: labelled.rect,
                            evidence: {
                                buttonId: cid,
                                buttonName: cname,
                                dx: Number(dx.toFixed(2)),
                                dy: Number(dy.toFixed(2)),
                                buttonBounds: cbox,
                                labelBounds: labelled.rect,
                            },
                        })
                    );
                }
            }
            if (/(button|cta|btn)/.test(cname.toLowerCase()) && (cbox.height < 40 || cbox.width < 64)) {
                findings.push(
                    makeFinding("button_touch_target", `Button "${cname}" is ${Math.round(cbox.width)}×${Math.round(cbox.height)}px.`, {
                        pageId,
                        pageName,
                        shapeId: cid,
                        shapeName: cname,
                        bounds: cbox,
                    })
                );
            }
        }
        const isSystemShowcase = /brand overview|foundations|atoms|molecules|organisms/i.test(pageName);
        if (!isSystemShowcase && buttonStyles.size > 4) {
            findings.push(
                makeFinding("button_style_drift", `Page "${pageName}" mixes ${buttonStyles.size} button styles.`, {
                    pageId,
                    pageName,
                    evidence: { styles: Array.from(buttonStyles) },
                })
            );
        }

        // Out-of-bounds child shapes against the page frame.
        const pageFrames = shapes
            .filter(
                (shape) => shape.type === "frame" && !/^Root Frame$/i.test(String(shape.name ?? "")) && num(shape.width) >= 600
            )
            .sort((a, b) => num(b.width) * num(b.height) - num(a.width) * num(a.height));
        if (pageFrames.length > 0) {
            const frame = pageFrames[0];
            const frameBox = {
                x: num(frame.x),
                y: num(frame.y),
                width: num(frame.width),
                height: num(frame.height),
            };
            for (const shape of shapes) {
                if (shape.id === frame.id || shape.id === "00000000-0000-0000-0000-000000000000") continue;
                const box = {
                    x: num(shape.x),
                    y: num(shape.y),
                    width: num(shape.width),
                    height: num(shape.height),
                };
                if (box.width <= 0 || box.height <= 0) continue;
                if (
                    box.x < frameBox.x - 12 ||
                    box.y < frameBox.y - 12 ||
                    box.x + box.width > frameBox.x + frameBox.width + 12 ||
                    box.y + box.height > frameBox.y + frameBox.height + 12
                ) {
                    findings.push(
                        makeFinding("out_of_bounds_shape", `Shape "${shape.name ?? shape.id}" extends outside "${frame.name}".`, {
                            pageId,
                            pageName,
                            shapeId: String(shape.id ?? ""),
                            shapeName: String(shape.name ?? ""),
                            bounds: box,
                            evidence: { frameId: frame.id, frameBounds: frameBox },
                        })
                    );
                }
            }
        }

        if (contentPage && !textEntries.some(({ shape }) => textStyle(shape).fontSize > 24)) {
            findings.push(
                makeFinding("missing_page_heading", `Page "${pageName}" has no heading larger than 24px.`, {
                    pageId,
                    pageName,
                })
            );
        }

        if (pageFontSizes.size > 12) {
            findings.push(
                makeFinding("type_scale_noise", `Page "${pageName}" uses ${pageFontSizes.size} distinct type sizes.`, {
                    pageId,
                    pageName,
                    evidence: { fontSizes: Array.from(pageFontSizes).sort((a, b) => a - b) },
                })
            );
        }

        const layoutShapes = shapes.filter(
            (shape) => ["frame", "rect", "circle", "path"].includes(String(shape.type)) && !/^Root Frame$/i.test(String(shape.name ?? ""))
        );
        let offGrid = 0;
        for (const shape of layoutShapes) {
            const values = [num(shape.x), num(shape.y), num(shape.width), num(shape.height)];
            if (values.some((value) => Math.abs(value - Math.round(value / 4) * 4) > 0.01)) offGrid += 1;
        }
        if (layoutShapes.length >= 8 && offGrid / layoutShapes.length > 0.25) {
            findings.push(
                makeFinding("off_grid_layout", `${offGrid} of ${layoutShapes.length} container shapes on "${pageName}" are off the 4px grid.`, {
                    pageId,
                    pageName,
                    evidence: { offGrid, total: layoutShapes.length, ratio: Number((offGrid / layoutShapes.length).toFixed(2)) },
                }, "P3")
            );
        }
    }

    // File-level design-system checks.
    if (profile === "design-system" || profile === "excellent") {
        if (!hasColorTokens) {
            findings.push(
                makeFinding("missing_color_tokens", "The file defines no design tokens.", {
                    evidence: { tokenCount },
                })
            );
        }
        if (!hasComponents && componentList.length === 0) {
            findings.push(
                makeFinding("missing_components", "The file defines no reusable components.", {
                    evidence: { componentCount: componentList.length },
                })
            );
        }
        const typed = Array.isArray(typographies) ? typographies.length : Object.keys(obj(typographies)).length;
        if (typed === 0) {
            findings.push(
                makeFinding("missing_typography_tokens", "The file defines no typography tokens or typographies.", {
                    evidence: { typographies: typed },
                })
            );
        }
        for (const component of componentList) {
            const rec = obj(component);
            const name = String(rec.name ?? "");
            const path = String(rec.path ?? "");
            const qualified = path ? `${path} / ${name}` : name;
            if (name && !/(atoms|molecules|organisms|components|foundations|utilities)\s*\//i.test(qualified)) {
                findings.push(
                    makeFinding("component_naming", `Component "${name}" has no atomic-tier prefix.`, {
                        evidence: { componentId: rec.id, name, path },
                    }, "P3")
                );
            }
        }
    }
    if (allFills.size > 24) {
        findings.push(
            makeFinding("color_drift", `The file contains ${allFills.size} distinct solid fill colors.`, {
                evidence: { fillCount: allFills.size, colors: Array.from(allFills).slice(0, 40) },
            }, "P2")
        );
    }
    if (globalFamilies.size > 2) {
        findings.push(
            makeFinding("font_fallback", `The file mixes ${globalFamilies.size} font families.`, {
                evidence: { families: Array.from(globalFamilies) },
            }, "P2")
        );
    }

    // Duplicate pages are reported once at file level.
    for (const [name, count] of seenNames) {
        if (name && count > 1) {
            findings.push(
                makeFinding("duplicate_page_name", `${count} pages are named "${name}".`, {
                    evidence: { pageName: name, count },
                })
            );
        }
    }

    // Deduplicate identical findings produced from shared geometry or multi-line data.
    const deduped: Finding[] = [];
    const seen = new Set<string>();
    for (const finding of findings) {
        const key = [finding.ruleId, finding.pageId ?? "", finding.shapeId ?? "", finding.message, finding.evidence?.otherShapeId ?? ""].join("|");
        if (seen.has(key)) continue;
        seen.add(key);
        deduped.push(finding);
    }

    const severityOrder: Record<Severity, number> = { P0: 0, P1: 1, P2: 2, P3: 3 };
    deduped.sort((a, b) => severityOrder[a.severity] - severityOrder[b.severity] || a.ruleId.localeCompare(b.ruleId));

    const counts: Record<Severity, number> = { P0: 0, P1: 0, P2: 0, P3: 0 };
    const categoryScores: Record<string, number> = {};
    const categoryRulePenalties: Record<string, Map<string, { count: number; severity: Severity }>> = {};
    for (const category of Object.keys(CATEGORY_WEIGHTS)) {
        categoryScores[category] = 100;
        categoryRulePenalties[category] = new Map();
    }
    for (const finding of deduped) {
        counts[finding.severity] += 1;
        const category = CATEGORY_WEIGHTS[finding.category] !== undefined ? finding.category : "content";
        const rules = categoryRulePenalties[category] ?? (categoryRulePenalties[category] = new Map());
        const key = finding.ruleId;
        const existing = rules.get(key);
        if (existing) {
            existing.count += 1;
            if (SEVERITY_PENALTY[finding.severity] > SEVERITY_PENALTY[existing.severity]) {
                existing.severity = finding.severity;
            }
        } else {
            rules.set(key, { count: 1, severity: finding.severity });
        }
    }
    for (const category of Object.keys(CATEGORY_WEIGHTS)) {
        let penalty = 0;
        for (const { count, severity } of categoryRulePenalties[category]?.values() ?? []) {
            // Repeated instances of one rule within a large file still matter,
            // but they must not flatten the whole category score to zero.
            penalty += SEVERITY_PENALTY[severity] * (1 + 0.15 * Math.log2(Math.max(1, count)));
        }
        categoryScores[category] = Math.max(0, Math.min(100, 100 - penalty));
    }
    let weighted = 0;
    for (const [category, weight] of Object.entries(CATEGORY_WEIGHTS)) {
        weighted += (categoryScores[category] ?? 100) * weight;
    }
    const score = Math.round((weighted / 100) * 10) / 10;
    const grade = score >= 95 ? "A+" : score >= 90 ? "A" : score >= 85 ? "B" : score >= 75 ? "C" : score >= 60 ? "D" : "F";
    const blockers: string[] = [];
    if (counts.P0 > gate.maxP0) blockers.push(`P0 count ${counts.P0} exceeds ${gate.maxP0}`);
    if (counts.P1 > gate.maxP1) blockers.push(`P1 count ${counts.P1} exceeds ${gate.maxP1}`);
    if (counts.P2 > gate.maxP2) blockers.push(`P2 count ${counts.P2} exceeds ${gate.maxP2}`);
    if (score < minScore) blockers.push(`score ${score} is below ${minScore}`);
    const disposition = counts.P0 > 0 || score < 60 ? "rebuild" : blockers.length > 0 ? "fix" : "ship";
    const passed = disposition === "ship";

    const visibleFindings = maxFindings > 0 ? deduped.slice(0, maxFindings) : deduped;
    const ruleSummary = DESIGN_QUALITY_RULES.map((rule) => ({
        ...rule,
        count: deduped.filter((finding) => finding.ruleId === rule.id).length,
    })).filter((rule) => includePassing || rule.count > 0);

    const topActions = deduped
        .filter((finding) => finding.severity === "P0" || finding.severity === "P1" || finding.severity === "P2")
        .slice(0, 10)
        .map((finding) => ({
            ruleId: finding.ruleId,
            severity: finding.severity,
            pageName: finding.pageName,
            shapeName: finding.shapeName,
            shapeId: finding.shapeId,
            problem: finding.message,
            fix: finding.fix,
        }));

    const auditPageIds = new Set(selectedPages.map((page) => String(page.id ?? "")));
    const auditedObjects = selectedPages.reduce((total, page) => total + Object.keys(obj(page.objects)).length, 0);

    return {
        gate: {
            name: "Penpot MCP Minimum Quality Gate",
            version: "1.0",
            profile,
            minScore,
            required: { maxP0: gate.maxP0, maxP1: gate.maxP1, maxP2: gate.maxP2 },
            score,
            grade,
            passed,
            disposition,
            blockers,
        },
        summary: {
            pagesAudited: selectedPages.length,
            pagesInFile: pages.length,
            objectsAudited: auditedObjects,
            findings: deduped.length,
            counts,
            pageIds: Array.from(auditPageIds),
            components: componentList.length,
            tokens: tokenCount,
            distinctFills: allFills.size,
            fontFamilies: Array.from(globalFamilies),
        },
        categories: Object.fromEntries(
            Object.entries(CATEGORY_WEIGHTS).map(([category, weight]) => [
                category,
                { score: categoryScores[category] ?? 100, weight },
            ])
        ),
        topActions,
        rules: ruleSummary,
        findings: visibleFindings,
        truncated: visibleFindings.length < deduped.length,
        evaluatedAt: new Date().toISOString(),
    };
}

export function buildDesignQualityRubric(): Record<string, unknown> {
    return {
        name: "Penpot MCP Minimum Quality Gate",
        version: "1.0",
        intent: "A near-exceptional design is not declared by the maker; it earns a ship disposition from fresh evidence and explicit rules.",
        principles: [
            "Two-tier review: deterministic measurements gate the build; an independent fresh-eyes critic judges taste and hierarchy.",
            "No LLM assigns the score; every deduction maps to a stable rule id and a concrete shape-level fix.",
            "P0 blocks always; P1 blocks the excellent profile; P2 must be cleared or explicitly justified before ship.",
            "Fix the source design ops, not the audit output; re-run the gate on the new file revision.",
            "A passing audit is necessary, not sufficient: the fresh-eyes review pass still inspects rendered evidence.",
        ],
        profiles: PROFILE_GATES,
        scoring: {
            categories: CATEGORY_WEIGHTS,
            severityPenalty: SEVERITY_PENALTY,
            grades: { "A+": ">=95", A: ">=90", B: ">=85", C: ">=75", D: ">=60", F: "<60" },
            disposition: {
                ship: "Score >= profile threshold, zero P0/P1, and P2 count within profile cap.",
                fix: "No P0 and score >= 60, but one or more threshold or severity caps are missed.",
                rebuild: "Any P0 finding or score below 60; repair structurally rather than polishing.",
            },
        },
        workflow: [
            "1. Write a direction contract: thesis, own-world, story, first viewport, and material/form decisions.",
            "2. Build foundations first: color/typography/spacing tokens, then atoms, molecules, organisms as components.",
            "3. Compose pages from components and tokens; snap containers to the 4/8pt grid and reserve one clear primary CTA per screen.",
            "4. Create text through the MCP text ops so position-data is generated; center button labels with tight measured boxes or align+verticalAlign then regenerate position-data.",
            "5. Run audit_design_quality after every page or batch; treat every P0/P1 as blocking and clear P2 findings for the excellent profile.",
            "6. Fix only the named shapes, re-run audit_design_quality, and keep iterating until disposition=ship and score >= 92.",
            "7. Run a fresh-context visual review of rendered pages; passing the deterministic gate never substitutes for taste review.",
        ],
        reviewPasses: [
            { id: "evidence", name: "Evidence", question: "Was every audited page and viewport actually rendered and inspected?", borrowedFrom: "Impeccable finish reviewer check 0" },
            { id: "truth", name: "Truth & content", question: "Is all copy real, specific, and free of placeholders and invented claims?", borrowedFrom: "Impeccable truth pass / content quality" },
            { id: "accessibility", name: "Accessibility", question: "Does every text/background pair meet WCAG 2.2 AA contrast and touch-target minimums?", borrowedFrom: "WCAG 2.2 AA / UI UX Pro Max priority 1-2" },
            { id: "hierarchy", name: "Visual hierarchy", question: "Does each page lead with one clear focal point, readable scale, and intentional whitespace?", borrowedFrom: "Impeccable fidelity / UX heuristics" },
            { id: "layout", name: "Layout & alignment", question: "Are text, labels, cards, and grid edges aligned and free of clipping or collisions?", borrowedFrom: "UI craft floor / 8pt spacing" },
            { id: "typography", name: "Typography", question: "Is the type scale disciplined, line height readable, and line length controlled?", borrowedFrom: "UI UX Pro Max typography rules" },
            { id: "color", name: "Color discipline", question: "Does the palette stay semantic, accessible, and tokenized rather than ad hoc?", borrowedFrom: "Material semantic color / color discipline" },
            { id: "system", name: "System & components", question: "Are reusable components and tokens carrying the pages, with consistent variants and naming?", borrowedFrom: "Atomic design / design-system completeness" },
            { id: "floor", name: "Craft floor", question: "Are banned slop patterns (emoji icons, gradient text, arbitrary shadows, placeholder copy) absent?", borrowedFrom: "Impeccable craft floor / slop detector" },
            { id: "fresh", name: "Fresh-eyes critic", question: "Would a design director ship this without asking for another pass?", borrowedFrom: "adversarial critic / StyleSeed pre-ship gate" },
        ],
        rules: DESIGN_QUALITY_RULES,
    };
}
