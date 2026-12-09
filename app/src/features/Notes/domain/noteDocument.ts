import {
  DEFAULT_DOCUMENT_APPEARANCE,
  ExtractedAttachmentPreview,
} from "@screens/Notes/domain/models";
import {
  NotesItem,
  NotesRichNode,
  NotesRichMark,
  NotesAttachment,
  NotesRichDocument,
  NotesDocumentEnvelope,
  NotesDocumentAppearance,
} from "@types";
import { getAttachmentPreviewKind } from "@screens/Notes/domain/attachments";

export const NOTE_IMAGE_NODE_TYPE = "noteImage";
export const NOTE_AUDIO_NODE_TYPE = "noteAudio";
export const NOTE_ATTACHMENT_NODE_TYPE = "noteAttachment";

const LEGACY_ATTACH_REGEX = /\{\{ATTACH:([a-zA-Z0-9-]+)\}\}/g;
const DEFAULT_PREVIEW_MAX_LENGTH = 90;

const createEmptyRichDocument = (): NotesRichDocument => ({
  type: "doc",
  content: [{ type: "paragraph" }],
});

export const createDefaultDocumentEnvelope = (): NotesDocumentEnvelope => ({
  version: 1,
  appearance: { ...DEFAULT_DOCUMENT_APPEARANCE },
  doc: createEmptyRichDocument(),
});

const isRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === "object" && value !== null && !Array.isArray(value);

const normalizeAppearance = (raw: unknown): NotesDocumentAppearance => {
  if (!isRecord(raw)) return { ...DEFAULT_DOCUMENT_APPEARANCE };

  const themePreset =
    raw.themePreset === "default" ||
    raw.themePreset === "midnight" ||
    raw.themePreset === "sepia" ||
    raw.themePreset === "slate" ||
    raw.themePreset === "paper"
      ? raw.themePreset
      : DEFAULT_DOCUMENT_APPEARANCE.themePreset;

  const fontScale =
    raw.fontScale === "sm" || raw.fontScale === "md" || raw.fontScale === "lg"
      ? raw.fontScale
      : DEFAULT_DOCUMENT_APPEARANCE.fontScale;

  return { themePreset, fontScale };
};

const normalizeRichDocument = (raw: unknown): NotesRichDocument => {
  if (
    isRecord(raw) &&
    raw.type === "doc" &&
    Array.isArray(raw.content) &&
    raw.content.length > 0
  ) {
    return {
      type: "doc",
      content: raw.content as NotesRichNode[],
    };
  }
  return createEmptyRichDocument();
};

/**
 * Builds an inline editor node representing an image, audio recording, or document/file attachment.
 */
export const createAttachmentNode = (
  attachment: NotesAttachment,
  preview?: ExtractedAttachmentPreview,
): NotesRichNode => {
  const previewKind = getAttachmentPreviewKind(attachment);

  if (previewKind === "image") {
    return {
      type: NOTE_IMAGE_NODE_TYPE,
      attrs: {
        attachmentId: attachment.id,
        name: attachment.name,
        mimeType: attachment.mimeType,
        size: attachment.size,
        caption: "",
        widthPercent: 100,
        align: "center",
      },
    };
  }

  if (previewKind === "audio") {
    return {
      type: NOTE_AUDIO_NODE_TYPE,
      attrs: {
        attachmentId: attachment.id,
        name: attachment.name,
        mimeType: attachment.mimeType,
        size: attachment.size,
        durationMs: attachment.durationMs ?? null,
      },
    };
  }

  return {
    type: NOTE_ATTACHMENT_NODE_TYPE,
    attrs: {
      attachmentId: attachment.id,
      name: attachment.name,
      mimeType: attachment.mimeType,
      size: attachment.size,
      kind:
        previewKind === "pdf"
          ? "pdf"
          : previewKind === "text"
            ? "text"
            : "file",
      previewText: preview?.previewText ?? null,
      pageCount: preview?.pageCount ?? null,
    },
  };
};

const convertLegacyTextToDocument = (
  rawText: string,
  attachments: readonly NotesAttachment[] = [],
): NotesRichDocument => {
  if (!rawText.trim()) return createEmptyRichDocument();

  const attachmentMap = new Map(attachments.map((item) => [item.id, item]));
  const lines = rawText.split("\n");
  const nodes: NotesRichNode[] = [];
  let pendingBulletItems: NotesRichNode[] = [];

  const flushBullets = () => {
    if (pendingBulletItems.length === 0) return;
    nodes.push({
      type: "bulletList",
      content: pendingBulletItems,
    });
    pendingBulletItems = [];
  };

  const pushTextOrAttachments = (line: string, asBullet: boolean) => {
    const cleanTextSegments: string[] = [];
    const inlineAttachmentNodes: NotesRichNode[] = [];

    let lastIdx = 0;
    const regex = new RegExp(LEGACY_ATTACH_REGEX.source, "g");
    let match = regex.exec(line);
    while (match) {
      const before = line.slice(lastIdx, match.index);
      if (before) cleanTextSegments.push(before);
      const attachment = attachmentMap.get(match[1]);
      if (attachment) {
        inlineAttachmentNodes.push(createAttachmentNode(attachment));
      }
      lastIdx = regex.lastIndex;
      match = regex.exec(line);
    }
    const tail = line.slice(lastIdx);
    if (tail) cleanTextSegments.push(tail);

    const joined = cleanTextSegments.join("");

    if (asBullet) {
      pendingBulletItems.push({
        type: "listItem",
        content: [
          {
            type: "paragraph",
            content: joined ? [{ type: "text", text: joined }] : [],
          },
        ],
      });
    } else {
      flushBullets();
      if (joined || inlineAttachmentNodes.length === 0) {
        nodes.push({
          type: "paragraph",
          content: joined ? [{ type: "text", text: joined }] : [],
        });
      }
    }

    if (inlineAttachmentNodes.length > 0) {
      flushBullets();
      nodes.push(...inlineAttachmentNodes);
    }
  };

  for (const line of lines) {
    if (line.startsWith("- ")) {
      pushTextOrAttachments(line.slice(2), true);
    } else {
      pushTextOrAttachments(line, false);
    }
  }

  flushBullets();
  return nodes.length > 0
    ? { type: "doc", content: nodes }
    : createEmptyRichDocument();
};

/**
 * Parses serialized note content (JSON envelope, raw ProseMirror doc, or legacy plain text) into a canonical envelope.
 */
export const parseNoteDocumentEnvelope = (
  rawContent: string,
  attachments: readonly NotesAttachment[] = [],
): NotesDocumentEnvelope => {
  const trimmed = (rawContent || "").trim();
  if (!trimmed) return createDefaultDocumentEnvelope();

  if (trimmed.startsWith("{")) {
    try {
      const parsed: unknown = JSON.parse(trimmed);
      if (isRecord(parsed)) {
        if (parsed.version === 1 && "doc" in parsed) {
          return {
            version: 1,
            appearance: normalizeAppearance(parsed.appearance),
            doc: normalizeRichDocument(parsed.doc),
          };
        }
        if (parsed.type === "doc") {
          return {
            version: 1,
            appearance: { ...DEFAULT_DOCUMENT_APPEARANCE },
            doc: normalizeRichDocument(parsed),
          };
        }
      }
    } catch {
      // Ignore errors
    }
  }

  return {
    version: 1,
    appearance: { ...DEFAULT_DOCUMENT_APPEARANCE },
    doc: convertLegacyTextToDocument(rawContent, attachments),
  };
};

/**
 * Serializes a rich document envelope into a deterministic JSON string for SQLite storage.
 */
export const serializeNoteDocumentEnvelope = (
  envelope: NotesDocumentEnvelope,
): string =>
  JSON.stringify({
    version: 1,
    appearance: normalizeAppearance(envelope.appearance),
    doc: normalizeRichDocument(envelope.doc),
  });

const walkNodes = (
  nodes: readonly NotesRichNode[] | undefined,
  visitor: (node: NotesRichNode) => void,
): void => {
  if (!nodes) return;
  for (const node of nodes) {
    visitor(node);
    if (node.content) walkNodes(node.content, visitor);
  }
};

/**
 * Collects every attachment ID currently referenced inside a serialized or legacy note document.
 */
const extractAttachmentIdsFromDocument = (rawContent: string): Set<string> => {
  const ids = new Set<string>();
  const envelope = parseNoteDocumentEnvelope(rawContent);

  walkNodes(envelope.doc.content, (node) => {
    if (
      (node.type === NOTE_IMAGE_NODE_TYPE ||
        node.type === NOTE_AUDIO_NODE_TYPE ||
        node.type === NOTE_ATTACHMENT_NODE_TYPE) &&
      typeof node.attrs?.attachmentId === "string" &&
      node.attrs.attachmentId
    ) {
      ids.add(node.attrs.attachmentId);
    }
  });

  const legacyMatches = rawContent.matchAll(LEGACY_ATTACH_REGEX);
  for (const match of legacyMatches) {
    if (match[1]) ids.add(match[1]);
  }

  return ids;
};

/**
 * Computes attachment IDs present on a persisted note that are no longer referenced in draft content.
 */
export const findRemovedAttachmentIds = (
  draftContent: string,
  existingAttachments: readonly NotesAttachment[],
): string[] => {
  if (existingAttachments.length === 0) return [];
  const referencedIds = extractAttachmentIdsFromDocument(draftContent);
  return existingAttachments
    .filter((attachment) => !referencedIds.has(attachment.id))
    .map((attachment) => attachment.id);
};

const extractInlineText = (
  nodes: readonly NotesRichNode[] | undefined,
): string => {
  if (!nodes) return "";
  return nodes
    .map((node) => {
      if (node.type === "text") return node.text || "";
      if (node.type === "hardBreak") return "\n";
      if (node.content) return extractInlineText(node.content);
      return "";
    })
    .join("");
};

const collectPlainLines = (
  nodes: readonly NotesRichNode[] | undefined,
  lines: string[],
): void => {
  if (!nodes) return;

  for (const node of nodes) {
    switch (node.type) {
      case "paragraph":
      case "heading":
      case "codeBlock": {
        const text = extractInlineText(node.content).trim();
        if (text) lines.push(text);
        break;
      }
      case "blockquote": {
        const innerLines: string[] = [];
        collectPlainLines(node.content, innerLines);
        innerLines.forEach((line) => lines.push(`"${line}"`));
        break;
      }
      case "bulletList": {
        node.content?.forEach((item) => {
          const inner: string[] = [];
          collectPlainLines(item.content, inner);
          if (inner.length > 0) lines.push(`• ${inner.join(" ")}`);
        });
        break;
      }
      case "orderedList": {
        node.content?.forEach((item, index) => {
          const inner: string[] = [];
          collectPlainLines(item.content, inner);
          if (inner.length > 0) lines.push(`${index + 1}. ${inner.join(" ")}`);
        });
        break;
      }
      case "taskList": {
        node.content?.forEach((item) => {
          const inner: string[] = [];
          collectPlainLines(item.content, inner);
          const prefix = item.attrs?.checked ? "☑" : "☐";
          if (inner.length > 0) lines.push(`${prefix} ${inner.join(" ")}`);
        });
        break;
      }
      case NOTE_IMAGE_NODE_TYPE: {
        const caption =
          typeof node.attrs?.caption === "string"
            ? node.attrs.caption.trim()
            : "";
        const name =
          typeof node.attrs?.name === "string" ? node.attrs.name.trim() : "";
        if (caption) lines.push(caption);
        else if (name) lines.push(`[${name}]`);
        break;
      }
      case NOTE_AUDIO_NODE_TYPE:
      case NOTE_ATTACHMENT_NODE_TYPE: {
        const name =
          typeof node.attrs?.name === "string" ? node.attrs.name.trim() : "";
        if (name) lines.push(`[${name}]`);
        break;
      }
      default: {
        if (node.content) collectPlainLines(node.content, lines);
      }
    }
  }
};

/**
 * Extracts clean plain text from a rich note document for previews, search, and sharing.
 */
export const extractPlainTextFromDocument = (
  rawContent: string,
  attachments: readonly NotesAttachment[] = [],
): string => {
  const envelope = parseNoteDocumentEnvelope(rawContent, attachments);
  const lines: string[] = [];
  collectPlainLines(envelope.doc.content, lines);
  return lines.join("\n").trim();
};

/**
 * Computes character and word counts for the text content of a rich note document.
 */
export const countDocumentStats = (
  rawContent: string,
): { characters: number; words: number } => {
  const plainText = extractPlainTextFromDocument(rawContent);
  if (!plainText) return { characters: 0, words: 0 };

  const characters = plainText.replace(/\n/g, "").length;
  const words = plainText.split(/\s+/).filter(Boolean).length;
  return { characters, words };
};

/**
 * Builds a concise preview snippet for Notes list cards.
 */
export const buildNotePreviewText = (
  rawContent: string,
  emptyFallback: string,
  attachments: readonly NotesAttachment[] = [],
  maxLength: number = DEFAULT_PREVIEW_MAX_LENGTH,
): string => {
  const collapsed = extractPlainTextFromDocument(rawContent, attachments)
    .replace(/\s+/g, " ")
    .trim();
  if (!collapsed) return emptyFallback;
  if (collapsed.length <= maxLength) return collapsed;
  return `${collapsed.slice(0, maxLength)}...`;
};

const formatMarkdownInline = (
  nodes: readonly NotesRichNode[] | undefined,
): string => {
  if (!nodes) return "";
  return nodes
    .map((node) => {
      if (node.type === "hardBreak") return "  \n";
      if (node.type !== "text") {
        return node.content ? formatMarkdownInline(node.content) : "";
      }

      let value = node.text || "";
      const marks: readonly NotesRichMark[] = node.marks || [];
      for (const mark of marks) {
        if (mark.type === "code") value = `\`${value}\``;
        else if (mark.type === "bold") value = `**${value}**`;
        else if (mark.type === "italic") value = `*${value}*`;
        else if (mark.type === "strike") value = `~~${value}~~`;
        else if (mark.type === "underline") value = `<u>${value}</u>`;
        else if (mark.type === "link" && typeof mark.attrs?.href === "string") {
          value = `[${value}](${mark.attrs.href})`;
        }
      }
      return value;
    })
    .join("");
};

const convertBlockNodesToMarkdown = (
  nodes: readonly NotesRichNode[] | undefined,
  indent: string = "",
): string[] => {
  if (!nodes) return [];
  const blocks: string[] = [];

  for (const node of nodes) {
    switch (node.type) {
      case "heading": {
        const level =
          typeof node.attrs?.level === "number"
            ? Math.min(3, Math.max(1, node.attrs.level))
            : 1;
        blocks.push(
          `${"#".repeat(level)} ${formatMarkdownInline(node.content)}`,
        );
        break;
      }
      case "paragraph": {
        blocks.push(`${indent}${formatMarkdownInline(node.content)}`);
        break;
      }
      case "blockquote": {
        const inner = convertBlockNodesToMarkdown(node.content);
        blocks.push(inner.map((line) => `> ${line}`).join("\n"));
        break;
      }
      case "horizontalRule": {
        blocks.push("---");
        break;
      }
      case "codeBlock": {
        const codeText = extractInlineText(node.content);
        blocks.push(`\`\`\`\n${codeText}\n\`\`\``);
        break;
      }
      case "bulletList": {
        const items =
          node.content?.map((item) => {
            const inner = convertBlockNodesToMarkdown(
              item.content,
              `${indent}  `,
            );
            const first = inner[0]?.trimStart() || "";
            const rest = inner.slice(1).join("\n");
            return rest
              ? `${indent}- ${first}\n${rest}`
              : `${indent}- ${first}`;
          }) || [];
        blocks.push(items.join("\n"));
        break;
      }
      case "orderedList": {
        const items =
          node.content?.map((item, idx) => {
            const inner = convertBlockNodesToMarkdown(
              item.content,
              `${indent}  `,
            );
            const first = inner[0]?.trimStart() || "";
            const rest = inner.slice(1).join("\n");
            return rest
              ? `${indent}${idx + 1}. ${first}\n${rest}`
              : `${indent}${idx + 1}. ${first}`;
          }) || [];
        blocks.push(items.join("\n"));
        break;
      }
      case "taskList": {
        const items =
          node.content?.map((item) => {
            const checked = Boolean(item.attrs?.checked);
            const inner = convertBlockNodesToMarkdown(
              item.content,
              `${indent}  `,
            );
            const first = inner[0]?.trimStart() || "";
            const rest = inner.slice(1).join("\n");
            const marker = checked ? "- [x]" : "- [ ]";
            return rest
              ? `${indent}${marker} ${first}\n${rest}`
              : `${indent}${marker} ${first}`;
          }) || [];
        blocks.push(items.join("\n"));
        break;
      }
      case NOTE_IMAGE_NODE_TYPE: {
        const label =
          (typeof node.attrs?.caption === "string" &&
            node.attrs.caption.trim()) ||
          (typeof node.attrs?.name === "string" && node.attrs.name) ||
          "image";
        blocks.push(
          `![${label}](attachment:${String(node.attrs?.attachmentId || "")})`,
        );
        break;
      }
      case NOTE_AUDIO_NODE_TYPE:
      case NOTE_ATTACHMENT_NODE_TYPE: {
        const name = String(node.attrs?.name || "attachment");
        blocks.push(
          `[${name}](attachment:${String(node.attrs?.attachmentId || "")})`,
        );
        break;
      }
      default: {
        if (node.content) {
          blocks.push(...convertBlockNodesToMarkdown(node.content, indent));
        }
      }
    }
  }

  return blocks;
};

/**
 * Exports a note title and structured document to readable Markdown text.
 */
export const exportDocumentToMarkdown = (
  title: string,
  rawContent: string,
): string => {
  const envelope = parseNoteDocumentEnvelope(rawContent);
  const bodyBlocks = convertBlockNodesToMarkdown(envelope.doc.content).filter(
    (block) => block.trim().length > 0,
  );
  const heading = title.trim() ? `# ${title.trim()}` : "";
  return [heading, ...bodyBlocks].filter(Boolean).join("\n\n");
};

/**
 * Filters notes case-insensitively across titles, document text, and attachment filenames.
 */
export const prioritizeSearchMatches = (
  notes: readonly NotesItem[],
  rawQuery: string,
): NotesItem[] => {
  const normalized = rawQuery.trim().toLowerCase();
  if (!normalized) return [...notes];

  const titleMatches: NotesItem[] = [];
  const contentMatches: NotesItem[] = [];

  for (const item of notes) {
    if (item.title.toLowerCase().includes(normalized)) {
      titleMatches.push(item);
      continue;
    }

    const plainText = extractPlainTextFromDocument(
      item.content,
      item.attachments,
    ).toLowerCase();
    const hasAttachmentNameMatch = item.attachments.some((att) =>
      att.name.toLowerCase().includes(normalized),
    );

    if (plainText.includes(normalized) || hasAttachmentNameMatch) {
      contentMatches.push(item);
    }
  }

  return [...titleMatches, ...contentMatches];
};

/**
 * Looks up a note by ID across normal and unlocked hidden note collections.
 */
export const findNoteById = (
  notes: readonly NotesItem[],
  hiddenNotes: readonly NotesItem[],
  noteId: string | undefined,
): NotesItem | undefined => {
  if (!noteId) return undefined;
  return (
    notes.find((item) => item.id === noteId) ??
    hiddenNotes.find((item) => item.id === noteId)
  );
};
