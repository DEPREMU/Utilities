import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { getAllPathsSync } from "@commonSrc/serverOrElectron/fs.ts";

const require = createRequire(import.meta.url);
const workerPath = require.resolve("pdfjs-dist/build/pdf.worker.min.mjs");

const { app } = getAllPathsSync();

const publicDir = path.join(app, "public");
const destination = path.join(publicDir, "pdf.worker.min.mjs");

fs.mkdirSync(publicDir, { recursive: true });
fs.copyFileSync(workerPath, destination);

// eslint-disable-next-line no-console
console.log(`PDF.js worker copied to: ${destination}`);
