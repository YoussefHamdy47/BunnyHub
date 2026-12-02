"use client";

import { PickerPreview } from "@/components/games/picker-preview";
import { Button, Spinner } from "@/components/ui/button";
import { Picker } from "@/components/ui/picker";
import { RoleName } from "@/components/ui/role-name";
import { Sheet } from "@/components/ui/sheet";
import { channelChoices, channelName, cleanName, pickerRoles, usualChannel } from "@/lib/settings";
import { ConfirmButton } from "./confirm";
import { HUE_ICON, IconTile } from "./icons";
import { PanelBar, PreviewFrame, Split, Step } from "./panel";
import { Blocked, useSettings } from "./provider";

export const PICKER = "picker";
export const PICKER_NAME = "Role Picker";

export function RolesEditor({ onLeave }: { onLeave: () => void }) {
  const e = useSettings();
  const { guild, busy } = e;
  const posted = guild.rolePicker;
  // A channel that was deleted isn't suggested again.
  const start = posted && guild.channels.some((c) => c.id === posted.channelId && c.canPost) ? posted.channelId : usualChannel(guild);
  const value = (e.drafts[PICKER]?.draft as string | undefined) ?? start;
  const { offered, left, deals } = pickerRoles(guild);
  const off = !!e.locked || busy !== null;
  const working = busy === PICKER;
  const channel = value ? channelName(guild, value) : "#your-channel";
  const where = <bdi className="font-semibold">{channelName(guild, posted?.channelId ?? null)}</bdi>;

  async function post() {
    if (!value) return e.tell(PICKER, { tone: "bad", text: "Pick a channel first." });
    if (!(await e.run(PICKER, { kind: "picker.post", channelId: value }))) return;
    e.done("roles", PICKER_NAME);
    onLeave();
  }
  const leave = () => {
    if (!working) e.discard(PICKER);
    onLeave();
  };
  const label = posted ? "Post again" : "Post";
  const disabled = off || offered.length === 0 || !value;
  return (
    <Sheet
      title={PICKER_NAME}
      hue="roles"
      wide
      icon={<IconTile icon={HUE_ICON.roles!} on={!!posted} />}
      onAsk={leave}
      footer={
        <PanelBar
          keys={[PICKER]}
          onContinue={() => void post()}
          asking={false}
          onKeep={leave}
          onDiscard={leave}
          sentence={offered.length === 0 ? "There are no roles to offer yet." : value ? `Posts the role picker in ${channel}.` : "Pick a channel."}
          muted={disabled}
        >
          {posted ? (
            <ConfirmButton label={label} variant="primary" choice="Post again" title="Post the role picker again?" run={() => void post()} disabled={disabled} busy={working}>
              <p>
                The one in {where} stays. Delete it in Discord if you want only one.
              </p>
            </ConfirmButton>
          ) : (
            <Button onClick={() => void post()} disabled={disabled} aria-busy={working}>
              {working && <Spinner />} {label}
            </Button>
          )}
        </PanelBar>
      }
    >
      <Blocked />
      <Split
        shown
        form={
          <fieldset disabled={off} className="min-w-0 space-y-8">
            <legend className="sr-only">{PICKER_NAME}</legend>
            <Step title="Roles it offers">
              {offered.length === 0 ? (
                <p className="text-muted-foreground">None yet. Give a free-games section or the Deals Board a ping role.</p>
              ) : (
                <ul className="space-y-1.5">
                  {offered.map(({ role, name }) => (
                    <li key={role.id} className="wrap-anywhere">
                      <RoleName name={`@${cleanName(role.name)}`} color={role.color} className="font-semibold" />
                      <span className="text-muted-foreground"> for {cleanName(name, 200)}</span>
                    </li>
                  ))}
                </ul>
              )}
            </Step>
            {left.length > 0 && (
              <Step title="Left out">
                <ul className="space-y-2.5">
                  {left.map(({ role, why }) => (
                    <li key={role.id} className="wrap-anywhere">
                      <RoleName name={`@${cleanName(role.name)}`} color={role.color} className="font-semibold" />
                      <span className="block text-muted-foreground">{why}</span>
                    </li>
                  ))}
                </ul>
              </Step>
            )}
            <Step title="Where?">
              <Picker
                label="Channel"
                value={value}
                onChange={(v) => e.set(PICKER, v)}
                options={channelChoices(guild, value)}
                placeholder="Pick a channel"
                none="BunnyNexus can’t see any channels here. Give it View Channel and Send Messages in one."
                disabled={off}
              />
              {posted && <p className="mt-3 wrap-anywhere">There’s a picker in {where} now. Posting again doesn’t remove it.</p>}
            </Step>
          </fieldset>
        }
        preview={
          <PreviewFrame channel={channel} said={`The role picker in ${channel}, with ${offered.length} ${offered.length === 1 ? "button" : "buttons"}: ${offered.map((o) => o.name).join("; ")}.`}>
            <PickerPreview offered={offered} deals={deals} />
          </PreviewFrame>
        }
      />
    </Sheet>
  );
}
