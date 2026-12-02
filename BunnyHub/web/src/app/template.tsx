/** A template remounts on every navigation, so each page fades in as it opens. */
export default function Template({ children }: { children: React.ReactNode }) {
  return <div className="fade-page">{children}</div>;
}
