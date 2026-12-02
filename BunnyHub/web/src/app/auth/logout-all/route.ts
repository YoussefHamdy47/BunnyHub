import type { NextRequest } from "next/server";
import { logout } from "@/server/logout";

export function POST(request: NextRequest) {
  return logout(request, "/sessions");
}
