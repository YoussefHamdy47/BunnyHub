import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";

/** The repository's contract/ folder (Bot API contract v1). */
export const CONTRACT_DIR = path.resolve(__dirname, "..", "..", "contract");

export function fixture(name: string): unknown {
  return JSON.parse(readFileSync(path.join(CONTRACT_DIR, name), "utf8"));
}

export function fixtureNames(): string[] {
  return readdirSync(CONTRACT_DIR).filter((f) => f.endsWith(".json")).sort();
}
