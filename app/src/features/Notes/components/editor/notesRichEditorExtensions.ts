import {
  NOTE_AUDIO_NODE_TYPE,
  NOTE_IMAGE_NODE_TYPE,
  NOTE_ATTACHMENT_NODE_TYPE,
} from "@screens/Notes/domain/noteDocument";
import TextAlign from "@tiptap/extension-text-align";
import StarterKit from "@tiptap/starter-kit";
import { Placeholder } from "@tiptap/extensions";
import { Color, TextStyle } from "@tiptap/extension-text-style";
import { NoteImageNodeView } from "@screens/Notes/components/editor/NoteImageNodeView";
import { NoteAudioNodeView } from "@screens/Notes/components/editor/NoteAudioNodeView";
import { TaskItem, TaskList } from "@tiptap/extension-list";
import { Node, mergeAttributes } from "@tiptap/core";
import { ReactNodeViewRenderer } from "@tiptap/react";
import { NoteAttachmentNodeView } from "@screens/Notes/components/editor/NoteAttachmentNodeView";

const NoteImageExtension = Node.create({
  name: NOTE_IMAGE_NODE_TYPE,
  group: "block",
  atom: true,
  draggable: true,
  selectable: true,

  addAttributes() {
    return {
      attachmentId: { default: "" },
      src: { default: "" },
      name: { default: "" },
      mimeType: { default: null },
      size: { default: null },
      caption: { default: "" },
      widthPercent: { default: 100 },
      align: { default: "center" },
    };
  },

  parseHTML() {
    return [{ tag: `div[data-type="${NOTE_IMAGE_NODE_TYPE}"]` }];
  },

  renderHTML({ HTMLAttributes }) {
    return [
      "div",
      mergeAttributes(HTMLAttributes, { "data-type": NOTE_IMAGE_NODE_TYPE }),
    ];
  },

  addNodeView() {
    return ReactNodeViewRenderer(NoteImageNodeView);
  },
});

const NoteAudioExtension = Node.create({
  name: NOTE_AUDIO_NODE_TYPE,
  group: "block",
  atom: true,
  draggable: true,
  selectable: true,

  addAttributes() {
    return {
      attachmentId: { default: "" },
      name: { default: "" },
      mimeType: { default: null },
      size: { default: null },
      durationMs: { default: null },
    };
  },

  parseHTML() {
    return [{ tag: `div[data-type="${NOTE_AUDIO_NODE_TYPE}"]` }];
  },

  renderHTML({ HTMLAttributes }) {
    return [
      "div",
      mergeAttributes(HTMLAttributes, { "data-type": NOTE_AUDIO_NODE_TYPE }),
    ];
  },

  addNodeView() {
    return ReactNodeViewRenderer(NoteAudioNodeView);
  },
});

const NoteAttachmentExtension = Node.create({
  name: NOTE_ATTACHMENT_NODE_TYPE,
  group: "block",
  atom: true,
  draggable: true,
  selectable: true,

  addAttributes() {
    return {
      attachmentId: { default: "" },
      name: { default: "" },
      mimeType: { default: null },
      size: { default: null },
      kind: { default: "file" },
      previewText: { default: null },
      pageCount: { default: null },
    };
  },

  parseHTML() {
    return [{ tag: `div[data-type="${NOTE_ATTACHMENT_NODE_TYPE}"]` }];
  },

  renderHTML({ HTMLAttributes }) {
    return [
      "div",
      mergeAttributes(HTMLAttributes, {
        "data-type": NOTE_ATTACHMENT_NODE_TYPE,
      }),
    ];
  },

  addNodeView() {
    return ReactNodeViewRenderer(NoteAttachmentNodeView);
  },
});

export const createNotesEditorExtensions = (placeholderText: string) => [
  StarterKit.configure({
    heading: {
      levels: [1, 2, 3],
    },
    link: {
      openOnClick: false,
      autolink: true,
      defaultProtocol: "https",
    },
    dropcursor: {
      width: 2,
    },
  }),
  TextAlign.configure({
    types: ["heading", "paragraph", "blockquote"],
  }),
  TaskList,
  TaskItem.configure({
    nested: true,
  }),
  TextStyle,
  Color,
  Placeholder.configure({
    placeholder: placeholderText,
  }),
  NoteImageExtension,
  NoteAudioExtension,
  NoteAttachmentExtension,
];
