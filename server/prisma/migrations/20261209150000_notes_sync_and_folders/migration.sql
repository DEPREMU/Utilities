-- AlterEnum
ALTER TYPE "SourceType" ADD VALUE IF NOT EXISTS 'document';

-- CreateTable
CREATE TABLE IF NOT EXISTS "note_folders" (
    "id" UUID NOT NULL,
    "name" TEXT NOT NULL,
    "userId" UUID NOT NULL,
    "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "updatedAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "deletedAt" TIMESTAMPTZ,

    CONSTRAINT "note_folders_pkey" PRIMARY KEY ("id")
);

-- AlterTable
ALTER TABLE "notes"
  DROP COLUMN IF EXISTS "folderId",
  ADD COLUMN "folderId" UUID,
  ADD COLUMN IF NOT EXISTS "deletedAt" TIMESTAMPTZ;

-- AlterTable
ALTER TABLE "note_sources"
  ADD COLUMN IF NOT EXISTS "createdAt" TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
  ADD COLUMN IF NOT EXISTS "deletedAt" TIMESTAMPTZ;

-- CreateIndex
CREATE INDEX IF NOT EXISTS "note_folders_userId_updatedAt_idx" ON "note_folders"("userId", "updatedAt");

-- CreateIndex
CREATE INDEX IF NOT EXISTS "notes_userId_updatedAt_idx" ON "notes"("userId", "updatedAt");

-- CreateIndex
CREATE INDEX IF NOT EXISTS "note_sources_noteId_idx" ON "note_sources"("noteId");

-- AddForeignKey
ALTER TABLE "note_folders" ADD CONSTRAINT "note_folders_userId_fkey" FOREIGN KEY ("userId") REFERENCES "users"("userId") ON DELETE CASCADE ON UPDATE CASCADE;

-- AddForeignKey
ALTER TABLE "notes" ADD CONSTRAINT "notes_folderId_fkey" FOREIGN KEY ("folderId") REFERENCES "note_folders"("id") ON DELETE SET NULL ON UPDATE CASCADE;
