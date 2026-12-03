import fs from "fs";
import path from "path";
import { Script } from "../common";
import { Logger } from "@commonSrc/serverOrElectron/logger";
import { Directory, File } from "@commonSrc/serverOrElectron";

const logger = new Logger("build-autocomplete-dict");

const script = new Script();

const HEADER_MAGIC = "UDICT2";
const FORMAT_VERSION = 2;
const HEADER_SIZE = 32;
const NODE_RECORD_SIZE = 16;
const EDGE_RECORD_SIZE = 6;
const NO_ORIGINAL_REF = 0xffffffff;
const MAX_WORDS = 200_000;
const MAX_TOKEN_LENGTH = 40;

type Entry = {
  word: string;
  freq: number;
};

type TrieBuilderNode = {
  children: Map<number, number>;
  frequency: number;
  original: string | null;
};

const normalizeWord = (raw: string): string => {
  const trimmed = raw.trim().toLowerCase();
  if (!trimmed) return "";
  let out = "";
  for (const ch of trimmed) {
    if (/\p{L}/u.test(ch)) out += ch;
  }
  return out;
};

const parseInput = (filePath: string): Entry[] => {
  if (!fs.existsSync(filePath)) {
    throw new Error(`Input file not found: ${filePath}`);
  }

  const lines = fs.readFileSync(filePath, "utf8").split(/\r?\n/);
  const map = new Map<string, number>();

  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed) continue;

    const parts = trimmed.split(/\s+/);
    const word = normalizeWord(parts[0] ?? "");
    if (!word || word.length > MAX_TOKEN_LENGTH) continue;

    const parsedFreq = Number.parseInt(parts[1] ?? "1", 10);
    const freq = Number.isFinite(parsedFreq) && parsedFreq > 0 ? parsedFreq : 1;

    const current = map.get(word) ?? 0;
    if (freq > current) {
      map.set(word, freq);
    }
  }

  return [...map.entries()]
    .sort((a, b) => {
      if (a[1] !== b[1]) return b[1] - a[1];
      return a[0].localeCompare(b[0]);
    })
    .slice(0, MAX_WORDS)
    .map(([word, freq]) => ({ word, freq }));
};

const encodeUdict2 = (entries: Entry[]): Buffer => {
  const nodes: TrieBuilderNode[] = [
    { children: new Map<number, number>(), frequency: 0, original: null },
  ];
  let maxWordLength = 0;
  let totalEdges = 0;
  let wordCount = 0;

  for (const entry of entries) {
    if (entry.word.length > maxWordLength) {
      maxWordLength = entry.word.length;
    }

    let nodeIndex = 0;
    for (let i = 0; i < entry.word.length; i++) {
      const codeUnit = entry.word.charCodeAt(i);
      const currentNode = nodes[nodeIndex];
      let nextIndex = currentNode.children.get(codeUnit);
      if (nextIndex === undefined) {
        nextIndex = nodes.length;
        nodes.push({
          children: new Map<number, number>(),
          frequency: 0,
          original: null,
        });
        currentNode.children.set(codeUnit, nextIndex);
        totalEdges += 1;
      }
      nodeIndex = nextIndex;
    }

    const terminal = nodes[nodeIndex];
    if (terminal.original === null) {
      wordCount += 1;
    }
    if (entry.freq > terminal.frequency || terminal.original === null) {
      terminal.frequency = entry.freq >>> 0;
      terminal.original = entry.word;
    }
  }

  const nodeCount = nodes.length;
  const nodesOffset = HEADER_SIZE;
  const edgesOffset = nodesOffset + nodeCount * NODE_RECORD_SIZE;
  const stringsOffset = edgesOffset + totalEdges * EDGE_RECORD_SIZE;

  const stringChunks: Buffer[] = [];
  let stringPoolSize = 0;

  const nodesBuf = Buffer.alloc(nodeCount * NODE_RECORD_SIZE);
  const edgesBuf = Buffer.alloc(totalEdges * EDGE_RECORD_SIZE);
  let edgeCursor = 0;

  for (let i = 0; i < nodeCount; i++) {
    const node = nodes[i];
    const nodeOffset = i * NODE_RECORD_SIZE;

    let originalRef = NO_ORIGINAL_REF;
    let originalByteLen = 0;
    if (node.original !== null) {
      const utf8 = Buffer.from(node.original, "utf8");
      if (utf8.length <= 0xffff) {
        originalRef = stringPoolSize;
        originalByteLen = utf8.length;
        stringChunks.push(utf8);
        stringPoolSize += utf8.length;
      }
    }

    const sortedEdges = [...node.children.entries()].sort(
      (a, b) => a[0] - b[0],
    );
    const firstEdgeIndex = edgeCursor;
    const edgeCount = sortedEdges.length;

    for (const [charCode, targetIndex] of sortedEdges) {
      const edgeOffset = edgeCursor * EDGE_RECORD_SIZE;
      edgesBuf.writeUInt16LE(charCode & 0xffff, edgeOffset);
      edgesBuf.writeUInt32LE(targetIndex >>> 0, edgeOffset + 2);
      edgeCursor += 1;
    }

    nodesBuf.writeUInt32LE(node.frequency >>> 0, nodeOffset);
    nodesBuf.writeUInt32LE(originalRef >>> 0, nodeOffset + 4);
    nodesBuf.writeUInt16LE(originalByteLen & 0xffff, nodeOffset + 8);
    nodesBuf.writeUInt32LE(firstEdgeIndex >>> 0, nodeOffset + 10);
    nodesBuf.writeUInt16LE(edgeCount & 0xffff, nodeOffset + 14);
  }

  const headerBuf = Buffer.alloc(HEADER_SIZE);
  headerBuf.write(HEADER_MAGIC, 0, "ascii");
  headerBuf.writeUInt8(FORMAT_VERSION, 6);
  headerBuf.writeUInt8(1, 7);
  headerBuf.writeUInt32LE(wordCount >>> 0, 8);
  headerBuf.writeUInt32LE(nodeCount >>> 0, 12);
  headerBuf.writeUInt16LE(maxWordLength & 0xffff, 16);
  headerBuf.writeUInt16LE(0, 18);
  headerBuf.writeUInt32LE(nodesOffset >>> 0, 20);
  headerBuf.writeUInt32LE(edgesOffset >>> 0, 24);
  headerBuf.writeUInt32LE(stringsOffset >>> 0, 28);

  return Buffer.concat([headerBuf, nodesBuf, edgesBuf, ...stringChunks]);
};

const resolveDictOutputName = (txtFileName: string): string => {
  const baseName = path.basename(txtFileName);
  if (baseName.startsWith("autocomplete_")) {
    return baseName.replace(/^autocomplete_/, "").replace(/\.txt$/, ".dict");
  }
  return baseName.replace(/\.txt$/, ".dict");
};

const getAutocompleteDir = (): string => {
  return path.resolve(script.PATHS.app, "native", "autocomplete");
};

script.addStep("Find lexicon .txt files", async () => {
  const autocompleteDir = getAutocompleteDir();
  const dir = new Directory(autocompleteDir);
  const files = (await dir.readDir()).filter(
    (f) => f.startsWith("autocomplete_") && f.endsWith(".txt"),
  );
  script.addValue("txtFiles", files);
});

script.addStep("Build UDICT2 .dict files", async () => {
  const autocompleteDir = getAutocompleteDir();
  const files = script.getValue("txtFiles") as string[];

  for (const file of files) {
    const entries = parseInput(path.resolve(autocompleteDir, file));
    const output = encodeUdict2(entries);
    const outName = resolveDictOutputName(file);
    await new File(path.resolve(autocompleteDir, outName)).writeFile(output);
    logger.log(
      `Built ${outName} (UDICT2) from ${file} with ${entries.length} words (${output.length} bytes)`,
    );
  }
});

script.run();
