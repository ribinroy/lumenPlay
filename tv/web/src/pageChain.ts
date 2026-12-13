/**
 * Details ↔ person pages (and Details → More like this) open each other without end; the stack
 * must not grow without limit on a TV browser (Android ui/nav/ChainNav.kt, same rules):
 * - a page already on the stack (the same title — any of its copies — or the same person) is
 *   popped back to instead of stacking another copy (A → B → A is back to A);
 * - the run of such pages on top of the stack holds at most [MAX_CHAIN]: a new one drops the
 *   oldest of the run (Back from the oldest kept page goes to what was below the run).
 * A screen joins by setting Screen.pageKeys.
 */
import type { App, Screen } from "./app";
import type { PersonRef } from "./search";

export const MAX_CHAIN = 8;

/** A person page's key (title keys are MediaItem.key, "kind:server:id"). */
export function personPageKey(ref: PersonRef): string { return `person:${ref.kind}:${ref.serverId}:${ref.id}`; }

export type ChainPlan = { popTo: number } | { push: true; runStart: number; drop: number };

/** What opening a page with [keys] does to [stack] (each screen's pageKeys, bottom first; the topmost match wins). */
export function planChain(stack: ReadonlyArray<readonly string[] | undefined>, keys: readonly string[], max = MAX_CHAIN): ChainPlan {
  for (let i = stack.length - 1; i >= 0; i--) {
    const k = stack[i];
    if (k && k.some((x) => keys.indexOf(x) >= 0)) return { popTo: i };
  }
  let runStart = stack.length;
  while (runStart > 0 && stack[runStart - 1]) runStart--;
  return { push: true, runStart, drop: Math.max(0, stack.length - runStart - max + 1) };
}

/** Open the page with [keys]: back to it when it's on the stack, else [make] it on top (bounded run). */
export function openPage(app: App, keys: readonly string[], make: () => Screen): void {
  const stack = app.stackView();
  const plan = planChain(stack.map((s) => s.pageKeys), keys);
  if ("popTo" in plan) {
    for (let n = stack.length - 1 - plan.popTo; n > 0; n--) app.pop();
    return;
  }
  app.push(make(), plan.drop ? { from: plan.runStart, count: plan.drop } : undefined);
}
