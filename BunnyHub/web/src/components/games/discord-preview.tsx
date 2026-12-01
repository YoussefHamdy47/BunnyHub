import { ExternalLink } from "lucide-react";
import { Img } from "@/components/ui/img";
import { endsIn } from "@/lib/format";
import type { FreeGame } from "@/server/bot-api/schemas";
import avatar from "../../../public/brand/bunnynexus.png";
import { GameArt } from "./game-art";

/**
 * What a free-game post looks like in a Discord channel, drawn from a live game: the same parts as the bot's card
 * (FreebieComponentCards.single): art, title, the deal, the claim window, platforms and the claim button.
 * Discord's own dark colours on purpose, in both themes: it is a picture of Discord.
 */
export function DiscordPreview({ game, now }: { game: FreeGame; now: number }) {
  const ends = endsIn(game.endsAt, game.endEstimated, now);
  return (
    <figure className="overflow-hidden rounded-lg border border-[#1e1f22] bg-[#313338] text-[#dbdee1] shadow-2xl shadow-black/30" aria-label={`Example: how ${game.title} was posted in Discord`}>
      <div className="flex items-center gap-2 border-b border-[#1e1f22] bg-[#2b2d31] px-4 py-2.5 text-sm font-semibold text-[#f2f3f5]">
        <span className="text-lg leading-none text-[#80848e]" aria-hidden>#</span> free-games
      </div>
      <div className="flex gap-3 px-4 py-4">
        <Img src={avatar} alt="" width={40} height={40} className="size-10 shrink-0 rounded-full bg-white" />
        <div className="min-w-0 flex-1">
          <p className="text-[0.95rem]">
            <span className="font-semibold text-[#f2f3f5]">BunnyNexus</span>
            <span className="ml-1.5 rounded-[3px] bg-[#5865f2] px-1 py-px align-[1px] text-[0.625rem] font-semibold text-white">APP</span>
            <span className="ml-2 text-xs text-[#949ba4]">Today</span>
          </p>
          <p className="mt-0.5 text-[0.95rem]">
            <span className="rounded-[3px] bg-[#5865f2]/30 px-0.5 font-medium text-[#c9cdfb]">@Free Games</span>
          </p>
          <div className="mt-1.5 max-w-md overflow-hidden rounded-lg border border-[#3f4147] bg-[#2b2d31]">
            <GameArt title={game.title} image={game.image} horror={game.horror} sizes="448px" className="aspect-[16/9]" />
            <div className="space-y-2 p-3 text-sm">
              <p className="text-lg leading-snug font-bold text-[#00a8fc]">{game.title}</p>
              <hr className="border-[#3f4147]" />
              <p>
                <b className="text-[#f2f3f5]">The deal</b> {game.worth && <s className="text-[#949ba4]">{game.worth}</s>} <b className="text-[#f2f3f5]">Free</b>
              </p>
              <p>
                <b className="text-[#f2f3f5]">Claim window</b> {ends.text}
              </p>
              <p>
                <b className="text-[#f2f3f5]">Platforms</b> {game.platforms ?? game.store.name}
              </p>
              <hr className="border-[#3f4147]" />
              <span className="inline-flex items-center gap-1.5 rounded-[3px] bg-[#4e5058] px-3 py-1.5 font-medium text-white">
                Claim {game.title.length > 28 ? `${game.title.slice(0, 27)}…` : game.title} <ExternalLink className="size-3.5" aria-hidden />
              </span>
            </div>
          </div>
        </div>
      </div>
    </figure>
  );
}
