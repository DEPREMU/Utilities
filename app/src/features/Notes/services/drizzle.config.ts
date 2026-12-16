import { defineConfig } from "drizzle-kit";

export default defineConfig({
  out: "./drizzle",
  driver: "expo",
  schema: ["./schemas.ts"],
  dialect: "sqlite",
});
