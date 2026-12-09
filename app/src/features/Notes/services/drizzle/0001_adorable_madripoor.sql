ALTER TABLE `folders` ADD `deletedAt` text;--> statement-breakpoint
ALTER TABLE `folders` ADD `syncPending` integer DEFAULT true NOT NULL;--> statement-breakpoint
ALTER TABLE `note_attachments` ADD `deletedAt` text;--> statement-breakpoint
ALTER TABLE `notes` ADD `deletedAt` text;--> statement-breakpoint
ALTER TABLE `notes` ADD `syncPending` integer DEFAULT true NOT NULL;