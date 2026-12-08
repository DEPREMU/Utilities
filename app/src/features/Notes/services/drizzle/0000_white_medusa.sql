CREATE TABLE IF NOT EXISTS `folders` (
	`id` text PRIMARY KEY NOT NULL,
	`name` text NOT NULL,
	`createdAt` text NOT NULL,
	`updatedAt` text NOT NULL
);
--> statement-breakpoint
CREATE TABLE IF NOT EXISTS `note_attachments` (
	`id` text PRIMARY KEY NOT NULL,
	`noteId` text NOT NULL,
	`type` text NOT NULL,
	`name` text NOT NULL,
	`uri` text NOT NULL,
	`mimeType` text,
	`size` integer,
	`durationMs` integer,
	`createdAt` text NOT NULL,
	FOREIGN KEY (`noteId`) REFERENCES `notes`(`id`) ON UPDATE no action ON DELETE cascade
);
--> statement-breakpoint
CREATE INDEX IF NOT EXISTS `idx_note_attachments_noteId` ON `note_attachments` (`noteId`);--> statement-breakpoint
CREATE TABLE IF NOT EXISTS `notes` (
	`id` text PRIMARY KEY NOT NULL,
	`title` text NOT NULL,
	`content` text NOT NULL,
	`folderId` text,
	`isPinned` integer DEFAULT false NOT NULL,
	`isHidden` integer DEFAULT false NOT NULL,
	`createdAt` text NOT NULL,
	`updatedAt` text NOT NULL,
	`richTextRuns` text DEFAULT '[]' NOT NULL,
	FOREIGN KEY (`folderId`) REFERENCES `folders`(`id`) ON UPDATE no action ON DELETE set null
);
--> statement-breakpoint
CREATE INDEX IF NOT EXISTS `idx_notes_updatedAt` ON `notes` ("updatedAt" desc);--> statement-breakpoint
CREATE INDEX IF NOT EXISTS `idx_notes_folderId` ON `notes` (`folderId`);--> statement-breakpoint
CREATE INDEX IF NOT EXISTS `idx_notes_hidden` ON `notes` (`isHidden`);