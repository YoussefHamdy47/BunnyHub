/**
 * A game's title as shown: the ™ and ® stores add ("Battlefield™ 6") are dropped, the same rule the bot applies in
 * Discord (details/GameTitles.java). Only what is shown changes; links and IDs keep the store's spelling.
 */
const MARKS = /\s*[™®]/g;
/** "(TM)" and "(R)" written out, only in that exact form: "(R)evolution" stays. */
const WRITTEN = /\s*\((?:TM|R)\)(?=\s|$|[:,.!?)])/g;

export function plainTitle(title: string): string {
  const out = title.replace(MARKS, "").replace(WRITTEN, "").replace(/[ \t]{2,}/g, " ").trim();
  return out === "" ? title.trim() : out;
}
