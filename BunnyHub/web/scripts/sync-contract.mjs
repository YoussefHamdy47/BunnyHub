// Copies the contract files the website needs at build time (media hosts, version) from ../contract into
// src/contract, so the web service can be built from web/ alone. test/contract.test.ts fails if the copies drift.
import { copyFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import path from "node:path";

const web = path.dirname(path.dirname(fileURLToPath(import.meta.url)));
for (const name of ["media-hosts.json", "version.json"]) {
  copyFileSync(path.join(web, "..", "contract", name), path.join(web, "src", "contract", name));
  console.log(`copied contract/${name}`);
}
