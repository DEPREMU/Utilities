import { defineConfig } from "drizzle-kit";

export default defineConfig({
  dialect: "sqlite",
  driver: "expo",
  schema: "./src/features/Notes/services/schemas.ts",
  out: "./src/features/Notes/services/drizzle",
});
