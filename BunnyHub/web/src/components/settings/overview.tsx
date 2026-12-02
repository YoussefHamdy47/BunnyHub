import { AtSign, Bell, CircleAlert, Clock, Hash, LayoutList, type LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { StoreMark } from "@/components/games/store-mark";
import { RoleName } from "@/components/ui/role-name";
import { relative } from "@/lib/discord-text";
import { channelName, cleanName, DEAL_STORE_NAME, DEAL_STORES, dealsForm, launcherEmoji, problems, REMINDER_LABEL, sectionForm, STYLE_LABEL, type Section } from "@/lib/settings";
import { cn } from "@/lib/utils";
import type { Guild } from "@/server/bot-api/schemas";
import { OnOff } from "./parts";

const SHOWN = 4;

/** What's on and where, what needs fixing, and the changes the bot recorded. */
export function Overview({ guild, now }: { guild: Guild; now: number }) {
  const at = `/dashboard/${guild.id}`;
  const fix = problems(guild);
  return (
    <>
      {fix.length > 0 && (
        <section aria-labelledby="fix" className="notice mb-8 rounded-xl p-5" data-tone="bad">
          <h2 id="fix" className="heading flex items-center gap-2 text-2xl">
            <CircleAlert className="size-6" aria-hidden /> Needs Fixing
          </h2>
          <ul className="mt-3 space-y-3">
            {fix.map((p) => (
              <li key={p.where + p.text} className="wrap-anywhere">
                <a href={at + p.tab} className="font-semibold underline underline-offset-4">
                  {cleanName(p.where)}
                </a>
                <span className="block">{cleanName(p.text, 400)}</span>
              </li>
            ))}
          </ul>
        </section>
      )}
      <Group title="Free Games">
        {guild.sections.map((s) => (
          <SectionTile key={s.id} guild={guild} section={s} href={`${at}/free-games#${s.id}`} />
        ))}
      </Group>
      <Group title="Deals & Roles">
        <DealsTile guild={guild} href={`${at}/deals`} />
        <Tile href={`${at}/roles`} name="Role Picker" on={!!guild.rolePicker} words={["Posted", "Not posted"]}>
          {guild.rolePicker && <Line icon={Hash}>{channel(guild, guild.rolePicker.channelId)}</Line>}
        </Tile>
      </Group>
      <section aria-labelledby="changes" className="mb-6">
        <h2 id="changes" className="heading text-3xl">
          Recent Changes
        </h2>
        <p className="mt-1 mb-4 text-sm text-muted-foreground">Made on the website. Changes made in Discord aren’t recorded here.</p>
        {guild.changes.length === 0 ? (
          <p className="rounded-xl border bg-surface p-5">No changes yet.</p>
        ) : (
          <div className="rounded-xl border bg-surface px-5">
            <Changes list={guild.changes.slice(0, SHOWN)} now={now} />
            {guild.changes.length > SHOWN && (
              <details className="group border-t">
                <summary className="cursor-pointer py-3.5 font-semibold group-open:border-b">{guild.changes.length - SHOWN} more</summary>
                <Changes list={guild.changes.slice(SHOWN)} now={now} />
              </details>
            )}
          </div>
        )}
      </section>
    </>
  );
}

const channel = (guild: Guild, id: string | null) => <bdi>{channelName(guild, id).replace(/^#/, "")}</bdi>;

function Changes({ list, now }: { list: Guild["changes"]; now: number }) {
  return (
    <ul className="divide-y">
      {list.map((c) => (
        <li key={c.at + c.action + c.userId} className="grid gap-x-6 gap-y-0.5 py-3.5 sm:grid-cols-[10rem_1fr]">
          <div className="text-sm text-muted-foreground sm:pt-0.5">
            <bdi className="block truncate font-semibold text-foreground">{cleanName(c.name)}</bdi>
            <time dateTime={c.at}>{relative(c.at, now)}</time>
          </div>
          <p className="wrap-anywhere">{cleanName(c.summary, 400)}</p>
        </li>
      ))}
    </ul>
  );
}

function Group({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section aria-label={title} className="mb-10">
      <h2 className="heading mb-4 text-3xl">{title}</h2>
      <ul className="grid gap-4 sm:grid-cols-2">{children}</ul>
    </section>
  );
}

/** One thing the bot does here; the whole tile opens its settings. */
function Tile({ href, name, on, words, children }: { href: string; name: string; on: boolean; words?: [string, string]; children?: ReactNode }) {
  return (
    <li className="min-w-0">
      <a href={href} data-tint="" className={cn("flex h-full min-h-24 flex-col rounded-xl border p-5 transition-colors", on ? "dash-panel tile-on" : "border-dashed border-border-strong bg-surface hover:bg-surface-2")}>
        <span className="flex items-start justify-between gap-3">
          <span className="heading text-2xl wrap-anywhere">{name}</span>
          <OnOff on={on} words={words} />
        </span>
        {children && <span className="mt-4 flex flex-col gap-2">{children}</span>}
      </a>
    </li>
  );
}

function Line({ icon: Icon, children }: { icon: LucideIcon; children: ReactNode }) {
  return (
    <span className="flex items-start gap-2.5">
      <Icon className="mt-1 size-4 shrink-0 text-muted-foreground" aria-hidden />
      <span className="min-w-0 wrap-anywhere">{children}</span>
    </span>
  );
}

function Stores({ stores }: { stores: { id: string; name: string; emoji: string | null }[] }) {
  return (
    <span className="mt-2 flex flex-wrap gap-x-4 gap-y-2 border-t pt-4">
      {stores.map((s) => (
        <StoreMark key={s.id} name={s.name} emoji={s.emoji} size={18} className="text-sm font-medium [&>span]:whitespace-normal" />
      ))}
    </span>
  );
}

function Role({ guild, id }: { guild: Guild; id: string }) {
  const r = guild.roles.find((x) => x.id === id);
  return r ? <RoleName name={cleanName(r.name)} color={r.color} className="font-semibold" /> : <>a role that isn’t listed</>;
}

function SectionTile({ guild, section, href }: { guild: Guild; section: Section; href: string }) {
  const f = sectionForm(section);
  const on = section.launchers.filter((l) => l.on);
  return (
    <Tile href={href} name={cleanName(section.name)} on={section.on}>
      {section.on && (
        <>
          {[...new Set(on.map((l) => l.channelId))].map((c) => (
            <Line key={c} icon={Hash}>
              {channel(guild, c)}
            </Line>
          ))}
          {f.ping !== "none" && <Line icon={AtSign}>{f.ping === "own" ? "A role for each launcher" : <Role guild={guild} id={f.ping} />}</Line>}
          {section.reminderHours > 0 && (
            <Line icon={Bell}>
              Reminder {REMINDER_LABEL[section.reminderHours] ?? `${section.reminderHours} hours before`}
              {section.reminderPing ? ", with a ping" : ""}
            </Line>
          )}
          <Stores stores={on.map((l) => ({ id: l.id, name: cleanName(l.name), emoji: launcherEmoji(l.id) }))} />
        </>
      )}
    </Tile>
  );
}

function DealsTile({ guild, href }: { guild: Guild; href: string }) {
  const d = guild.dealsBoard;
  const f = dealsForm(d);
  return (
    <Tile href={href} name="Deals Board" on={d.on}>
      {d.on && (
        <>
          <Line icon={Hash}>{channel(guild, d.channelId)}</Line>
          <Line icon={LayoutList}>{STYLE_LABEL[f.style as "posts"]}</Line>
          {d.roleId && (
            <>
              <Line icon={AtSign}>
                <Role guild={guild} id={d.roleId} />
              </Line>
              <Line icon={Clock}>At least {f.pingEveryHours} hours between pings</Line>
              <Stores stores={DEAL_STORES.filter((s) => f.pingStores.includes(s)).map((s) => ({ id: s, name: DEAL_STORE_NAME[s], emoji: launcherEmoji(s) }))} />
            </>
          )}
        </>
      )}
    </Tile>
  );
}
