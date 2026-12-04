import { permanentRedirect } from "next/navigation";

/** The old address of the Console page (before contract v8). */
export default function OldConsolePage() {
  permanentRedirect("/console");
}
