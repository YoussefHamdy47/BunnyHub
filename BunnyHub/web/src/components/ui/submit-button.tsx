"use client";

import { useState, type ComponentProps, type ReactNode } from "react";
import { isOffline } from "@/lib/online";
import { Button, Spinner } from "./button";

/** A form's button: stays pressed with a spinner while the form is sent. */
export function SubmitButton({ children, variant = "secondary" }: { children: ReactNode; variant?: ComponentProps<typeof Button>["variant"] }) {
  const [busy, setBusy] = useState(false);
  return (
    <Button
      type="submit"
      variant={variant}
      aria-busy={busy}
      onClick={(e) => {
        // After the browser has started sending the form.
        if (!isOffline() && e.currentTarget.form?.checkValidity()) setTimeout(() => setBusy(true), 0);
      }}
    >
      {busy && <Spinner />}
      {children}
    </Button>
  );
}
