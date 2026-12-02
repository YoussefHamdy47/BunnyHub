"use server";

import { headers } from "next/headers";
import { hostConfig } from "@/lib/hosts";
import type { Outcome } from "@/lib/write-input";
import { botApi } from "@/server/bot-api/client";
import { serverEnv } from "@/server/env";
import { runWrite, writeState } from "@/server/guild-writes";
import { sessionToken } from "@/server/session";

/** Every change to a server's settings. Takes anything; runWrite checks it all. */
export async function save(input: unknown): Promise<Outcome> {
  return runWrite(input, {
    token: await sessionToken(),
    headers: await headers(),
    cookieKey: serverEnv().login?.cookieKey ?? null,
    dashboardOrigin: hostConfig().dashboardUrl.origin,
    bot: botApi(),
    state: writeState(),
  });
}
