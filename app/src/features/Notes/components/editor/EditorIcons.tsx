import React from "react";

interface IconProps {
  className?: string;
}

const SvgBase: React.FC<{
  children: React.ReactNode;
  className?: string;
}> = ({ children, className }) => (
  <svg
    fill="none"
    width="18"
    height="18"
    stroke="currentColor"
    viewBox="0 0 24 24"
    className={className}
    strokeWidth="2"
    aria-hidden="true"
    strokeLinecap="round"
    strokeLinejoin="round"
  >
    {children}
  </svg>
);

export const UndoIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="M9 14 4 9l5-5" />
    <path d="M4 9h10.5a5.5 5.5 0 0 1 5.5 5.5a5.5 5.5 0 0 1-5.5 5.5H11" />
  </SvgBase>
);

export const RedoIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="m15 14 5-5-5-5" />
    <path d="M20 9H9.5A5.5 5.5 0 0 0 4 14.5A5.5 5.5 0 0 0 9.5 20H13" />
  </SvgBase>
);

export const BoldIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="M6 12h9a4 4 0 0 1 0 8H7a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1h7a4 4 0 0 1 0 8" />
  </SvgBase>
);

export const ItalicIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <line x1="19" x2="10" y1="4" y2="4" />
    <line x1="14" x2="5" y1="20" y2="20" />
    <line x1="15" x2="9" y1="4" y2="20" />
  </SvgBase>
);

export const UnderlineIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="M6 4v6a6 6 0 0 0 12 0V4" />
    <line x1="4" x2="20" y1="20" y2="20" />
  </SvgBase>
);

export const StrikeIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="M16 4H9a3 3 0 0 0-2.83 4" />
    <path d="M14 12a4 4 0 0 1 0 8H6" />
    <line x1="4" x2="20" y1="12" y2="12" />
  </SvgBase>
);

export const BulletListIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <line x1="8" x2="21" y1="6" y2="6" />
    <line x1="8" x2="21" y1="12" y2="12" />
    <line x1="8" x2="21" y1="18" y2="18" />
    <line x1="3" x2="3.01" y1="6" y2="6" />
    <line x1="3" x2="3.01" y1="12" y2="12" />
    <line x1="3" x2="3.01" y1="18" y2="18" />
  </SvgBase>
);

export const OrderedListIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <line x1="10" x2="21" y1="6" y2="6" />
    <line x1="10" x2="21" y1="12" y2="12" />
    <line x1="10" x2="21" y1="18" y2="18" />
    <path d="M4 6h1v4" />
    <path d="M4 10h2" />
    <path d="M6 18H4c0-1 2-2 2-3s-1-1.5-2-1" />
  </SvgBase>
);

export const TaskListIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <rect x="3" y="5" width="6" height="6" rx="1.5" />
    <path d="m4.5 8 1 1 2-2" />
    <line x1="13" x2="21" y1="8" y2="8" />
    <rect x="3" y="14" width="6" height="6" rx="1.5" />
    <line x1="13" x2="21" y1="17" y2="17" />
  </SvgBase>
);

export const QuoteIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="M3 21c3 0 7-1 7-8V5c0-1.25-.756-2.017-2-2H4c-1.25 0-2 .75-2 1.972V11c0 1.25.75 2 2 2 1 0 1 0 1 1v1c0 1-1 2-2 2s-1 .008-1 1.031V20c0 1 0 1 1 1z" />
    <path d="M15 21c3 0 7-1 7-8V5c0-1.25-.757-2.017-2-2h-4c-1.25 0-2 .75-2 1.972V11c0 1.25.75 2 2 2h.75c0 2.25.25 4-2.75 4v3c0 1 0 1 1 1z" />
  </SvgBase>
);

export const DividerIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <line x1="3" x2="21" y1="12" y2="12" />
    <line x1="8" x2="16" y1="7" y2="7" opacity="0.4" />
    <line x1="8" x2="16" y1="17" y2="17" opacity="0.4" />
  </SvgBase>
);

export const LinkIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71" />
    <path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" />
  </SvgBase>
);

export const ImageIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <rect width="18" height="18" x="3" y="3" rx="2" ry="2" />
    <circle cx="9" cy="9" r="2" />
    <path d="m21 15-3.086-3.086a2 2 0 0 0-2.828 0L6 21" />
  </SvgBase>
);

export const DocumentIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z" />
    <path d="M14 2v4a2 2 0 0 0 2 2h4" />
    <path d="M10 9H8" />
    <path d="M16 13H8" />
    <path d="M16 17H8" />
  </SvgBase>
);

export const MicIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z" />
    <path d="M19 10v2a7 7 0 0 1-14 0v-2" />
    <line x1="12" x2="12" y1="19" y2="22" />
  </SvgBase>
);

export const AlignLeftIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <line x1="21" x2="3" y1="6" y2="6" />
    <line x1="15" x2="3" y1="12" y2="12" />
    <line x1="17" x2="3" y1="18" y2="18" />
  </SvgBase>
);

export const AlignCenterIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <line x1="21" x2="3" y1="6" y2="6" />
    <line x1="17" x2="7" y1="12" y2="12" />
    <line x1="19" x2="5" y1="18" y2="18" />
  </SvgBase>
);

export const AlignRightIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <line x1="21" x2="3" y1="6" y2="6" />
    <line x1="21" x2="9" y1="12" y2="12" />
    <line x1="21" x2="7" y1="18" y2="18" />
  </SvgBase>
);

export const AlignJustifyIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <line x1="3" x2="21" y1="6" y2="6" />
    <line x1="3" x2="21" y1="12" y2="12" />
    <line x1="3" x2="21" y1="18" y2="18" />
  </SvgBase>
);

export const PlayIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <polygon points="6 3 20 12 6 21 6 3" />
  </SvgBase>
);

export const PauseIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <rect x="6" y="4" width="4" height="16" />
    <rect x="14" y="4" width="4" height="16" />
  </SvgBase>
);

export const TrashIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="M3 6h18" />
    <path d="M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6" />
    <path d="M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2" />
  </SvgBase>
);

export const ExpandIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <polyline points="15 3 21 3 21 9" />
    <polyline points="9 21 3 21 3 15" />
    <line x1="21" x2="14" y1="3" y2="10" />
    <line x1="3" x2="10" y1="21" y2="14" />
  </SvgBase>
);

export const IndentIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <polyline points="3 8 7 12 3 16" />
    <line x1="21" x2="11" y1="12" y2="12" />
    <line x1="21" x2="11" y1="6" y2="6" />
    <line x1="21" x2="11" y1="18" y2="18" />
  </SvgBase>
);

export const OutdentIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <polyline points="7 8 3 12 7 16" />
    <line x1="21" x2="11" y1="12" y2="12" />
    <line x1="21" x2="11" y1="6" y2="6" />
    <line x1="21" x2="11" y1="18" y2="18" />
  </SvgBase>
);

export const ClearFormatIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <path d="m7 21-4.3-4.3c-1-1-1-2.5 0-3.4l9.6-9.6c1-1 2.5-1 3.4 0l5.6 5.6c1 1 1 2.5 0 3.4L13 21" />
    <path d="M22 21H7" />
    <path d="m5 11 9 9" />
  </SvgBase>
);

export const CodeIcon: React.FC<IconProps> = ({ className }) => (
  <SvgBase className={className}>
    <polyline points="16 18 22 12 16 6" />
    <polyline points="8 6 2 12 8 18" />
  </SvgBase>
);
