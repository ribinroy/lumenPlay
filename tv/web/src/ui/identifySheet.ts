/**
 * Identify / Refresh metadata / Unmatch (TODO item 8) in a right-side sheet (ui/sheet.ts; a
 * bottom sheet on phones): the remote's D-pad and touch both drive it.
 *  - Identify: the search field pre-filled with "Title (Year)" (or a pasted IMDb / TMDb id) +
 *    Search; the lead server's candidates (poster, year · source · id, overview); OK on one →
 *    the confirm card ("Match … on Plex and Jellyfin?") → Apply → one row per server.
 *  - Unmatch: confirm → results. Refresh metadata: runs at once → results.
 * Every server that has the title takes the action (matchPlan.ts); the results read
 * "Plex ✓ · Jellyfin ✓", a failed server says why ("Your Jellyfin user isn't an administrator.").
 * [done] runs when the sheet closes; changed = at least one server took it (the screen reloads).
 */
import { prefillQuery, type MatchAction, type MatchCandidate } from "../api/match";
import type { App } from "../app";
import { BROWSER_BUILD } from "../buildTarget";
import { artUrl } from "../demo";
import { matchLeadFor, matchTargetsFor, resolveMatchTargets, runMatchFor, searchCandidates } from "../identify";
import { matchSummary, serverNames, type ServerResult } from "../matchPlan";
import { applyFieldHints, fieldHints } from "../mobile/settingsNav";
import { KIND_LABEL, type MediaItem } from "../model";
import { h, serverGlyph } from "./dom";
import { pillButton, sideSheet, textField, wireFields, type Sheet } from "./sheet";

const TITLES: Record<MatchAction, string> = { identify: "Identify", refresh: "Refresh metadata", unmatch: "Unmatch" };
const RUNNING: Record<MatchAction, string> = { identify: "Applying", refresh: "Refreshing", unmatch: "Unmatching" };
const DONE: Record<MatchAction, string> = { identify: "Matched", refresh: "Metadata refreshed", unmatch: "Unmatched" };

const withYear = (name: string, year?: number) => (year ? `${name} (${year})` : name);

/** Open the sheet for [action] on [title] (a merged card: every copy is in `versions`). */
export function matchSheet(app: App, host: HTMLElement, title: MediaItem, action: MatchAction, done: (changed: boolean) => void): Sheet {
  // the card's copies first; every server's copy once the lookup answers (a Continue Watching
  // card knows only the one in progress) — searches and actions wait for the full set
  let targets = matchTargetsFor(title);
  const subject = targets[0] ?? title; // an episode card acts on its show
  let where = serverNames(targets) || KIND_LABEL[title.kind];
  const name = withYear(subject.title, subject.year);
  let changed = false;
  /** Re-draws the current stage once the full set is known (its "on Plex and Jellyfin" text). */
  let rescope: (() => void) | null = null;
  const full = resolveMatchTargets(app, title).then((t) => {
    if (t.length) targets = t;
    where = serverNames(targets) || KIND_LABEL[title.kind];
    const sub = sheet.el.querySelector(".sheet-sub");
    if (sub) sub.textContent = `${name} · on ${where}`;
    if (rescope) rescope();
    return targets;
  }, () => targets);
  const sheet = sideSheet(host, { title: TITLES[action], subtitle: `${name} · on ${where}`, width: 900, onClose: () => done(changed) }, (body, focus, close) => {
    const handlers = new Map<HTMLElement, () => void>();
    let busy = false;
    const on = (el: HTMLElement, fn: () => void) => { handlers.set(el, fn); return el; };
    const reset = () => { rescope = null; handlers.clear(); while (body.firstChild) body.removeChild(body.firstChild); body.scrollTop = 0; };

    // ── results (every action ends here) ──
    function showResults(results: ServerResult[]): void {
      reset();
      changed = results.some((r) => r.ok);
      const list = h("div", { class: "idf-results", "data-line": matchSummary(results) });
      results.forEach((r) => list.appendChild(h("div", { class: `idf-res ${r.ok ? "ok" : "fail"}` },
        h("span", { class: "idf-res-tile" }, serverGlyph(r.kind, "idf-res-glyph")),
        h("b", { text: KIND_LABEL[r.kind] }),
        h("span", { class: "idf-res-mark", text: r.ok ? "✓" : "✗" }),
        !r.ok && r.message ? h("span", { class: "idf-res-why", text: r.message }) : null)));
      const all = results.every((r) => r.ok);
      const head = h("div", { class: "idf-done", text: all ? DONE[action] : changed ? `${DONE[action]} on some servers` : "Nothing changed" });
      const ok = on(pillButton("Done", "done", true), close);
      body.append(head, list, h("div", { class: "sheet-actions end" }, ok));
      focus.set(ok);
    }

    function run(chosen?: MatchCandidate): void {
      if (busy) return;
      busy = true;
      reset();
      const status = h("div", { class: "idf-status busy", text: `${RUNNING[action]} on ${where}…` });
      body.appendChild(status);
      rescope = () => { status.textContent = `${RUNNING[action]} on ${where}…`; };
      void full.then((all) => runMatchFor(app, action, all, chosen)).then((results) => { busy = false; if (sheet.el.isConnected) showResults(results); });
    }

    // ── confirm (Identify: the picked candidate; Unmatch: what it clears) ──
    function confirm(c: MatchCandidate | null): void {
      reset();
      if (c) body.appendChild(candidateCard(c, "pick", false));
      body.appendChild(h("div", { class: "idf-confirm", text: c
        ? `Match “${name}” to ${withYear(c.name, c.year)} on ${where}?`
        : `Clear the match of “${name}” on ${where}? Its artwork, overview and IMDb / TMDb ids go until you identify it again.` }));
      const cancel = on(pillButton(c ? "Back" : "Cancel", "confirm"), c ? searchStage : close);
      const go = on(pillButton(c ? "Apply" : "Unmatch", "confirm", true), () => run(c ?? undefined));
      body.appendChild(h("div", { class: "sheet-actions end" }, cancel, go));
      focus.set(go);
      // Unmatch opens at once: its text names every server once they're known
      rescope = () => confirm(c);
    }

    // ── search (Identify) ──
    // the lead server: from the full set once known (a Jellyfin copy leads: its candidates carry ids)
    const searching = () => { const lead = matchLeadFor(app, targets); return lead ? `Searching on ${KIND_LABEL[lead.kind]}…` : ""; };
    let query = prefillQuery(subject.title, subject.year);
    let candidates: MatchCandidate[] = [];
    let status = "";
    let seq = 0;
    function fillList(list: HTMLElement): void {
      candidates.forEach((c, i) => list.appendChild(on(candidateCard(c, `c${i}`, true), () => confirm(c))));
    }
    function searchStage(): void {
      reset();
      const f = textField("Title (year), or an IMDb / TMDb id", "q", false, query);
      f.wrap.classList.add("idf-field");
      if (BROWSER_BUILD) applyFieldHints(f.input, fieldHints("Search", "", false, true));
      f.input.addEventListener("input", () => { query = f.input.value; });
      const go = on(pillButton("Search", "q"), () => search());
      wireFields(f.wrap, [f.input], focus, () => search());
      body.append(h("div", { class: "idf-search" }, f.wrap, go),
        h("div", { class: "sheet-hint idf-hint", text: "Title and (year), or paste an IMDb / TMDb id or link: tt0111161 · tmdb:278." }),
        h("div", { class: "idf-status", text: status }));
      const list = h("div", { class: "idf-list" });
      fillList(list);
      body.appendChild(list);
      focus.set((list.firstChild as HTMLElement | null) ?? f.wrap);
    }
    function search(): void {
      const mine = ++seq;
      candidates = [];
      status = searching();
      searchStage();
      void full.then((all) => {
        if (mine === seq && status !== searching()) {
          status = searching();
          const st = body.querySelector(".idf-status");
          if (st) st.textContent = status;
        }
        return searchCandidates(app, all, query);
      }).then((r) => {
        if (mine !== seq || !sheet.el.isConnected) return;
        candidates = r.candidates;
        status = r.error ?? (candidates.length ? "" : "No results. Try the title alone, another year, or an IMDb / TMDb id.");
        const input = document.activeElement;
        if (!(input instanceof HTMLInputElement && body.contains(input))) { searchStage(); return; }
        // still typing: keep the keyboard up, only the status and the list change
        const st = body.querySelector(".idf-status");
        if (st) st.textContent = status;
        const list = body.querySelector(".idf-list") as HTMLElement | null;
        if (list) { while (list.firstChild) list.removeChild(list.firstChild); fillList(list); }
      });
    }

    if (action === "identify") search();
    else if (action === "unmatch") confirm(null);
    else run();
    return { onOk(el) { if (!busy) { const fn = handlers.get(el); if (fn) fn(); } } };
  });
  sheet.el.classList.add("idf-layer");
  return sheet;
}

/** A candidate: poster, name, year · source · id, overview (2 lines; 4 on the confirm card). */
function candidateCard(c: MatchCandidate, row: string, focusable: boolean): HTMLElement {
  const poster = h("div", { class: "idf-poster" });
  const src = artUrl(c.poster, 120, 180);
  if (src) {
    const img = new Image();
    img.onload = () => { poster.style.backgroundImage = `url("${src}")`; };
    img.src = src;
  }
  const id = c.ids.imdb ?? (c.ids.tmdb ? `TMDb ${c.ids.tmdb}` : c.ids.tvdb ? `TVDb ${c.ids.tvdb}` : null);
  const sub = [c.year ? String(c.year) : null, c.source, id].filter(Boolean).join("  ·  ");
  const el = h("div", { class: `idf-cand${focusable ? "" : " pick"}` }, poster,
    h("div", { class: "idf-text" }, h("b", { text: c.name }), sub ? h("span", { class: "idf-sub", text: sub }) : null,
      c.overview ? h("p", { class: "idf-ov", text: c.overview }) : null));
  if (focusable) el.setAttribute("data-row", row);
  return el;
}
