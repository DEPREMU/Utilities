ALTER TABLE `folders` ADD `syncSource` text DEFAULT 'local' NOT NULL;--> statement-breakpoint
ALTER TABLE `notes` ADD `syncSource` text DEFAULT 'local' NOT NULL;