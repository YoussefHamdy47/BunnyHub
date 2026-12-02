"use client";

import { PageHead } from "@/components/site/page-head";
import { TryAgain } from "@/components/ui/try-again";

/** A page that failed part way, such as when a script couldn't be loaded on a bad connection. */
export default function PageError() {
  return (
    <div className="mx-auto max-w-7xl px-4 sm:px-6">
      <PageHead title="This page didn’t load">Check your internet connection, then try again.</PageHead>
      <TryAgain />
    </div>
  );
}
