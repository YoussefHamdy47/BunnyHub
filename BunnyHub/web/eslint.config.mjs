import { defineConfig, globalIgnores } from "eslint/config";
import nextVitals from "eslint-config-next/core-web-vitals";
import nextTs from "eslint-config-next/typescript";

const eslintConfig = defineConfig([
  ...nextVitals,
  ...nextTs,
  {
    rules: {
      // Section 9.1: React escapes all text; raw HTML is never rendered.
      "react/no-danger": "error",
      // Section 8.1: secrets are plain env names; nothing may be exposed to the browser.
      "no-restricted-syntax": [
        "error",
        {
          selector: "MemberExpression[object.object.name='process'][object.property.name='env'][property.name=/^NEXT_PUBLIC_/]",
          message: "NEXT_PUBLIC_ variables are not allowed: they are inlined into browser code.",
        },
      ],
    },
  },
  {
    // Client components must never import server-only code (the signing key lives there).
    files: ["src/components/**/*.tsx", "src/app/**/*.tsx"],
    ignores: ["src/app/**/page.tsx", "src/app/**/layout.tsx"],
    rules: {
      "no-restricted-imports": ["error", { patterns: [{ group: ["@/server/env", "@/server/public-data", "@/server/bot-api/*", "!@/server/bot-api/schemas"], message: "Server code is only imported by pages, layouts and route handlers." }] }],
    },
  },
  globalIgnores([".next/**", "out/**", "build/**", "coverage/**", "next-env.d.ts", "public/theme.js"]),
]);

export default eslintConfig;
