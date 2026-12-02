"use client";

import { Button, Spinner } from "@/components/ui/button";
import { RoleName } from "@/components/ui/role-name";
import { channelName, cleanName, pickerRoles, type Role } from "@/lib/settings";
import { Answer, CantUse, Card, ChannelSelect, Field } from "./parts";
import { useCard } from "./provider";

export function RolesCard() {
  const key = "picker";
  const { guild, value, off, set, run, tell, busy } = useCard<string>(key);
  const { offered, left } = pickerRoles(guild);
  const post = () => (value ? void run(key, { kind: "picker.post", channelId: value }) : tell(key, { tone: "bad", text: "Pick a channel first." }));
  return (
    <>
      <CantUse guild={guild} roles={false} />
      <Card id="role-picker" title="Role Picker">
        <p>Posts a message where members pick their own ping roles.</p>
        {guild.rolePicker && (
          <p className="mt-3 wrap-anywhere">
            Posted in <bdi className="font-semibold">{channelName(guild, guild.rolePicker.channelId)}</bdi>. Posting again doesn’t remove that message.
          </p>
        )}
        <div className="mt-6 grid gap-6 sm:grid-cols-2">
          <Roles title="Roles it offers" roles={offered} none="No ping roles are set. Give a free-games section a ping role, and it shows here." />
          {left.length > 0 && <Roles title="Left out" roles={left} note="These roles give permissions, or are above BunnyNexus’s own role." />}
        </div>
        <fieldset disabled={off} className="mt-6 max-w-md min-w-0">
          <legend className="sr-only">Post the role picker</legend>
          <Field label="Channel">{(i) => <ChannelSelect {...i} guild={guild} value={value} onChange={(v) => set(key, v)} />}</Field>
          <Button className="mt-5" onClick={post} aria-busy={busy === key}>
            {busy === key && <Spinner />} {guild.rolePicker ? "Post again" : "Post role picker"}
          </Button>
        </fieldset>
        <Answer cardKey={key} onContinue={post} />
      </Card>
    </>
  );
}

function Roles({ title, roles, none, note }: { title: string; roles: Role[]; none?: string; note?: string }) {
  return (
    <div className="min-w-0">
      <h3 className="font-semibold">{title}</h3>
      {roles.length === 0 ? (
        <p className="mt-2 text-muted-foreground">{none}</p>
      ) : (
        <ul className="mt-2 space-y-1">
          {roles.map((r) => (
            <li key={r.id} className="wrap-anywhere">
              <RoleName name={`@${cleanName(r.name)}`} color={r.color} className="font-medium" />
            </li>
          ))}
        </ul>
      )}
      {note && <p className="mt-2 text-sm text-muted-foreground">{note}</p>}
    </div>
  );
}
