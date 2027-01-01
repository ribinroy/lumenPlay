/**
 * Who is watching, and where what is theirs is kept (core ProfileScope): every person but the owner
 * has their own copy of a storage key, `<key>@<id>`. The owner's keep their plain names, so an
 * install with one user reads what it always did. No imports: anything that stores something
 * personal asks [profileKey].
 */
export const OWNER = "owner";

/**
 * Everything but letters, digits and [also], as a pattern. Built when the page loads, never written as
 * a literal: Samsung's 2019 TVs (Chrome 63) can't read `\p{…}`; there Latin letters are letters.
 */
export function notLetters(also = ""): RegExp {
  try { return new RegExp(`[^\\p{L}\\p{N}${also}]`, "gu"); } catch { return new RegExp(`[^a-z0-9À-ɏ${also}]`, "gi"); }
}
const NOT_IN_KEYS = notLetters("-");

let active = OWNER;
let count = 1;
let waiting = false;

/** The profile whose sign-ins and saved things are in use (in Kids: the one Kids was set up from). */
export function activeProfile(): string { return active; }
export function setActiveProfile(id: string): void { active = id || OWNER; waiting = false; }

/** "Who's watching?" is open at launch: until somebody is picked the owner's sign-ins are the active ones, whoever holds the remote. */
export function nobodyPicked(): boolean { return waiting; }
export function waitForPick(): void { waiting = true; }

/** More than one person: "Who's watching?" has a choice to offer. */
export function severalProfiles(): boolean { return count > 1; }
export function setProfileCount(n: number): void { count = n; }

/** [id] as the end of a storage key ("" for the owner). */
export function profileSuffix(id: string = active): string {
  return id === OWNER ? "" : `@${id.replace(NOT_IN_KEYS, "_").slice(0, 80)}`;
}
/** Where [base] is kept for [id] (default: who is watching). For anything one person chose or did. */
export function profileKey(base: string, id: string = active): string { return base + profileSuffix(id); }
