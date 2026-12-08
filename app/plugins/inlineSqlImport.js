import fs from "node:fs";
import path from "node:path";

export default function ({ types: t }) {
  return {
    name: "inline-sql-import",
    visitor: {
      ImportDeclaration(importPath, state) {
        const source = importPath.node.source.value;
        if (!source.endsWith(".sql")) return;
        if (!state.filename) return;

        const defaultSpecifier = importPath.node.specifiers.find((specifier) =>
          t.isImportDefaultSpecifier(specifier),
        );
        if (!defaultSpecifier) return;

        const resolvedPath = path.resolve(path.dirname(state.filename), source);
        const sqlContent = fs.readFileSync(resolvedPath, "utf8");

        importPath.replaceWith(
          t.variableDeclaration("const", [
            t.variableDeclarator(
              defaultSpecifier.local,
              t.stringLiteral(sqlContent),
            ),
          ]),
        );
      },
    },
  };
}
