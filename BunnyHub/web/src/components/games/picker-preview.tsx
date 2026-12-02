import { cleanName, launcherEmoji, logosOf, type Choosable } from "@/lib/settings";
import { B, Card, Divider, Key, Message, SubText } from "./discord-preview";
import { LauncherIcon } from "./launcher-icon";

/** Above this many the bot writes a plain list with rows of buttons under it. */
const WITH_BUTTONS = 10;
const MOST = 25;

/** The role picker as the bot posts it (FreebieServerSetup.rolePanelCard). */
export function PickerPreview({ offered, deals }: { offered: Choosable[]; deals: boolean }) {
  if (offered.length === 0) return <p className="px-4 py-10 text-center text-sm text-[#b5b6bd]">Nothing would be posted.</p>;
  const buttons = offered.slice(0, MOST);
  const rows = offered.length <= WITH_BUTTONS;
  return (
    <Message label="How the role picker is posted in Discord">
      <Card>
        <p className="text-xl leading-[1.375] font-bold">{deals ? "Free Game and Deal Pings" : "Free Game Pings"}</p>
        <p>Pick what you want to be pinged for. Tap a button again to remove that role.</p>
        {rows ? (
          <>
            <Divider />
            {offered.map((o) => (
              <div key={o.role.id} className="flex items-start gap-3">
                <Words o={o} />
                <div className="max-w-[55%] shrink-0">
                  <Button o={o} />
                </div>
              </div>
            ))}
          </>
        ) : (
          <>
            <div>
              {offered.map((o) => (
                <Words key={o.role.id} o={o} inline />
              ))}
            </div>
            <div className="flex flex-wrap gap-2">
              {buttons.map((o) => (
                <Button key={o.role.id} o={o} />
              ))}
            </div>
          </>
        )}
        <SubText>Roles only ping. They don’t unlock any channels.</SubText>
      </Card>
    </Message>
  );
}

function Words({ o, inline }: { o: Choosable; inline?: boolean }) {
  return (
    <p className="min-w-0 flex-1 wrap-anywhere">
      <B>{cleanName(o.name, 200)}</B> {!inline && <br />}
      {o.more !== "Every launcher and platform" &&
        logosOf(o.logos).map((id) => <LauncherIcon key={id} id={id} emoji={launcherEmoji(id)} size={22} className="mr-1 size-[1.375em] align-[-0.3em]" />)}
      {o.more}
    </p>
  );
}

function Button({ o }: { o: Choosable }) {
  const first = o.logos[0];
  return (
    <Key icon={first && launcherEmoji(first) ? <LauncherIcon id={first} emoji={launcherEmoji(first)} size={20} className="size-5" /> : null}>
      {cleanName(o.name, 80)}
    </Key>
  );
}
