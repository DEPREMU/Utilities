import { describe, expect, it } from "@jest/globals";
import {
  formatAudioTime,
  getAttachmentPreviewKind,
  mapAttachmentType,
  resolveAudioExtensionFromMime,
  resolveMimeTypeFromFile,
  sanitizeAttachmentFileName,
} from "@screens/Notes/domain/attachments";
import {
  BASE_LINE_STYLE,
  type NotesLineStyle,
} from "@screens/Notes/domain/models";
import {
  buildNotePreviewText,
  countEditableCharacters,
  findNoteById,
  findRemovedAttachmentIds,
  insertAttachmentMarker,
  parsePreviewBlocks,
  prioritizeSearchMatches,
  stripAttachmentMarkers,
} from "@screens/Notes/domain/noteContent";
import {
  applyListAutoBehavior,
  getLineIndexFromPosition,
  getLineStartPosition,
  remapLineStylesMapByLineCount,
  removeLineOnBackspaceAtStart,
  resolveLineTextStyle,
  toggleListBulletAtLine,
  updateLineStyleEntry,
} from "@screens/Notes/domain/richTextEditor";
import {
  hasConfiguredOwnPassword,
  normalizeNotesSettings,
  normalizeNoteTitle,
  validateFolderName,
  validateUnlockCandidate,
} from "@screens/Notes/domain/security";
import type { NotesAttachment, NotesItem } from "@types";

const makeAttachment = (
  overrides: Partial<NotesAttachment> = {},
): NotesAttachment => ({
  id: "att-1",
  noteId: "note-1",
  type: "image",
  name: "photo.png",
  uri: "file:///photo.png",
  mimeType: "image/png",
  size: 120,
  createdAt: "2026-01-01T00:00:00.000Z",
  ...overrides,
});

const makeNote = (overrides: Partial<NotesItem> = {}): NotesItem => ({
  id: "note-1",
  title: "Sample",
  content: "Body",
  folderId: null,
  isPinned: false,
  isHidden: false,
  createdAt: "2026-01-01T00:00:00.000Z",
  updatedAt: "2026-01-01T00:00:00.000Z",
  attachments: [],
  richTextRuns: [],
  ...overrides,
});

describe("Notes domain: noteContent", () => {
  it("strips complete attachment markers and counts editable chars excluding incomplete tags", () => {
    const raw = "Hello {{ATTACH:att-1}} world\n{{ATTACH:in-progress";
    expect(stripAttachmentMarkers("Hello {{ATTACH:att-1}}!")).toBe("Hello !");
    expect(countEditableCharacters(raw)).toBe("Hello  world\n".length);
  });

  it("builds normalized preview snippets with ellipsis truncation and fallback", () => {
    expect(buildNotePreviewText("{{ATTACH:a1}}   ", "Empty")).toBe("Empty");
    expect(buildNotePreviewText("  line1\n\nline2  ", "Empty")).toBe(
      "line1 line2",
    );
    const longText = "a".repeat(95);
    expect(buildNotePreviewText(longText, "Empty")).toBe(
      `${"a".repeat(90)}...`,
    );
  });

  it("inserts attachment markers at selection and identifies removed attachments", () => {
    const updated = insertAttachmentMarker("Hello world", "abc-1", {
      start: 5,
      end: 6,
    });
    expect(updated).toBe("Hello{{ATTACH:abc-1}}world");

    const removed = findRemovedAttachmentIds("Keep {{ATTACH:att-1}}", [
      makeAttachment({ id: "att-1" }),
      makeAttachment({ id: "att-2" }),
    ]);
    expect(removed).toEqual(["att-2"]);
  });

  it("parses ordered text and attachment preview blocks", () => {
    const blocks = parsePreviewBlocks(
      "Intro\n{{ATTACH:att-1}} middle {{ATTACH:att-2}} end",
    );
    expect(blocks).toEqual([
      { type: "text", value: "Intro\n", key: "text-0" },
      { type: "attachment", id: "att-1", key: "attachment-att-1-0" },
      { type: "text", value: " middle ", key: "text-1" },
      { type: "attachment", id: "att-2", key: "attachment-att-2-1" },
      { type: "text", value: " end", key: "text-tail" },
    ]);
  });

  it("prioritizes title matches ahead of content-only matches case-insensitively", () => {
    const notes = [
      makeNote({ id: "1", title: "Grocery", content: "buy budget milk" }),
      makeNote({ id: "2", title: "Budget Plan", content: "nothing" }),
      makeNote({ id: "3", title: "Other", content: "unrelated" }),
    ];

    const matched = prioritizeSearchMatches(notes, "  BUDGET ");
    expect(matched.map((item) => item.id)).toEqual(["2", "1"]);
    expect(findNoteById(notes, [makeNote({ id: "h1" })], "h1")?.id).toBe("h1");
  });
});

describe("Notes domain: richTextEditor", () => {
  it("resolves line index and start positions accurately", () => {
    const text = "alpha\nbeta\ngamma";
    expect(getLineIndexFromPosition(text, 0)).toBe(0);
    expect(getLineIndexFromPosition(text, 6)).toBe(1);
    expect(getLineIndexFromPosition(text, 12)).toBe(2);
    expect(getLineStartPosition(text, 0)).toBe(0);
    expect(getLineStartPosition(text, 1)).toBe(6);
    expect(getLineStartPosition(text, 2)).toBe(11);
  });

  it("remaps line styles on line insertion and deletion", () => {
    const initial: Record<number, NotesLineStyle> = {
      0: { ...BASE_LINE_STYLE, bold: true },
      1: { ...BASE_LINE_STYLE, italic: true, sizeLevel: 2 },
    };

    const afterInsert = remapLineStylesMapByLineCount(initial, 0, 2, 3);
    expect(afterInsert[0].bold).toBe(true);
    expect(afterInsert[1].bold).toBe(true);
    expect(afterInsert[2].italic).toBe(true);

    const afterDelete = remapLineStylesMapByLineCount(afterInsert, 0, 3, 2);
    expect(afterDelete[0].bold).toBe(true);
    expect(afterDelete[1].italic).toBe(true);
  });

  it("handles bullet continuation and empty bullet removal", () => {
    expect(applyListAutoBehavior("- item", "- item\n")).toEqual({
      value: "- item\n- ",
      cursor: 9,
    });

    expect(applyListAutoBehavior("title\n- ", "title\n- \n")).toEqual({
      value: "title\n",
      cursor: 6,
    });

    expect(applyListAutoBehavior("plain", "plain\n")).toEqual({
      value: "plain\n",
    });
  });

  it("toggles list prefix and removes line on backspace at column zero", () => {
    const toggledOn = toggleListBulletAtLine("first\nsecond", 1, {
      start: 8,
      end: 8,
    });
    expect(toggledOn.content).toBe("first\n- second");
    expect(toggledOn.selection).toEqual({ start: 10, end: 10 });

    const toggledOff = toggleListBulletAtLine(toggledOn.content, 1, {
      start: 10,
      end: 10,
    });
    expect(toggledOff.content).toBe("first\nsecond");
    expect(toggledOff.selection).toEqual({ start: 8, end: 8 });

    const merged = removeLineOnBackspaceAtStart("first\n", 1, {
      0: { ...BASE_LINE_STYLE, bold: true },
      1: { ...BASE_LINE_STYLE, italic: true },
    });
    expect(merged).toEqual({
      content: "first",
      lineStylesMap: { 0: { ...BASE_LINE_STYLE, bold: true } },
      selection: { start: 5, end: 5 },
      targetLineIndex: 0,
    });
  });

  it("resolves line text styles and updates style entries immutably", () => {
    const palette = { text: "#111", primary: "#222", error: "#333" };
    const updated = updateLineStyleEntry({}, 0, (style) => ({
      ...style,
      bold: true,
      sizeLevel: 2,
      customColor: "#abcdef",
    }));

    expect(resolveLineTextStyle(updated[0], palette)).toEqual({
      color: "#abcdef",
      fontSize: 20,
      fontWeight: "700",
      fontStyle: "normal",
    });
  });
});

describe("Notes domain: attachments & security", () => {
  it("resolves attachment types, MIME types, preview kinds, and audio helpers", () => {
    expect(mapAttachmentType("image/jpeg")).toBe("image");
    expect(mapAttachmentType("audio/wav")).toBe("audio");
    expect(mapAttachmentType("application/pdf")).toBe("document");
    expect(mapAttachmentType(null)).toBe("other");

    expect(resolveMimeTypeFromFile({ name: "report.PDF" })).toBe(
      "application/pdf",
    );
    expect(
      resolveMimeTypeFromFile({ name: "clip.mp3", mimeType: "audio/mp3" }),
    ).toBe("audio/mp3");
    expect(resolveMimeTypeFromFile({ name: "noext" })).toBeNull();

    expect(
      getAttachmentPreviewKind(makeAttachment({ mimeType: "image/png" })),
    ).toBe("image");
    expect(
      getAttachmentPreviewKind(makeAttachment({ mimeType: "application/pdf" })),
    ).toBe("pdf");
    expect(
      getAttachmentPreviewKind(makeAttachment({ mimeType: "audio/webm" })),
    ).toBe("audio");
    expect(
      getAttachmentPreviewKind(makeAttachment({ mimeType: "text/plain" })),
    ).toBe("file");

    expect(formatAudioTime(65)).toBe("01:05");
    expect(resolveAudioExtensionFromMime("audio/mp4")).toBe("m4a");
    expect(resolveAudioExtensionFromMime("audio/ogg")).toBe("ogg");
    expect(sanitizeAttachmentFileName("my file (1).pdf")).toBe(
      "my_file__1_.pdf",
    );
  });

  it("validates settings, folder names, titles, and unlock passwords", () => {
    expect(normalizeNotesSettings(undefined)).toEqual({
      syncEnabled: false,
      useVaultPassword: false,
    });
    expect(validateFolderName("   ")).toBeNull();
    expect(validateFolderName("  Work  ")).toBe("Work");
    expect(normalizeNoteTitle("   ", "Untitled")).toBe("Untitled");
    expect(hasConfiguredOwnPassword("secret")).toBe(true);
    expect(hasConfiguredOwnPassword("")).toBe(false);

    expect(
      validateUnlockCandidate({
        candidate: "vault-pass",
        ownPassword: "notes-pass",
        useVaultPassword: true,
        vaultPasswords: { private: "vault-pass" },
      }),
    ).toBe(true);

    expect(
      validateUnlockCandidate({
        candidate: "vault-pass",
        ownPassword: "notes-pass",
        useVaultPassword: false,
        vaultPasswords: { private: "vault-pass" },
      }),
    ).toBe(false);
  });
});
