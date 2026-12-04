/**
 * Identify / Refresh metadata / Unmatch (TODO item 8) in a right-side sheet (ui/sheet.ts; a
 * bottom sheet on phones): the remote's D-pad and touch both drive it.
 *  - Identify: the search box pre-filled with "Title Year" (or a pasted IMDb / TMDb id) + Search,
 *    the candidates (poster, year · source, overview); OK on one → the confirm card ("Match … on
 *    Plex and Jellyfin?") → Apply → one result per server ("Plex ✓ · Jellyfin ✓", or the reason).
 *  - Unmatch: confirm → result. Refresh metadata: runs at once → result.
 * Every server that has the title takes the action (matchPlan.ts). [done] runs when the sheet
 * closes; changed = at least one server took it (the screen reloads).
 */
import type { MatchAction, MatchCandidate } from "../api/match";
import { failureText } from "../api/match";
import { artUrl } from "../demo";
import { matchPlanFor, runMatchFor, searchCandidates } from "../identify";
import { allOk, planServers, resultLine, type MatchRequest, type MatchResult } from "../matchPlan";
import type { App } from "../app";
import { KIND_LABEL, type MediaItem } from "../model";
import { h, serverGlyph } from "./dom";
import { pillButton, sideSheet, textField, wireFields, type Sheet } from "./sheet";
import { defaultQueryText } from "../api/match";
import { BROWSER_BUILD } from "../buildTarget";
import { applyFieldHints, fieldHints } from "../mobile/settingsNav";

const TITLES: Record<MatchAction, string> = { identify: "Identify", refresh: "Refresh metadata", unmatch: "Unmatch" };

const titleWithYear = (name: string, year?: number) => (year ? `${name} (${year})` : name);

/** Open the sheet for [action] on [title] (a merged card: every copy is in `versions`). */
export function matchSheet(app: App, host: HTMLElement, title: MediaItem, action: MatchAction, done: (changed: boolean) => void): Sheet {
  const steps = matchPlanFor(app, title);
  const where = planServers(steps) || KIND_LABEL[title.kind];
  let changed = false;
  const sheet = sideSheet(host, { title: TITLES[action], subtitle: `${titleWithYear(title.title, title.year)} · on ${where}`, width: 900, onClose: () => done(changed) }, (body, focus, close) => {
    const handlers = new Map<HTMLElement, () => void>();
    let busy = false;
    const on = (el: HTMLElement, fn: () => void) => { handlers.set(el, fn); return el; };
    const reset = () => { handlers.clear(); while (body.firstChild) body.removeChild(body.firstChild); body.scrollTop = 0; };

    // ── results (every action ends here) ──
    function showResults(results: MatchResult[]): void {
      reset();
      changed = results.some((r) => r.ok);
      const list = h("div", { class: "idf-results", "data-line": resultLine(results) });
      results.forEach((r) => list.appendChild(h("div", { class: `idf-res ${r.ok ? "ok" : "fail"}` },
        h("span", { class: "idf-res-tile" }, serverGlyph(r.kind, "idf-res-glyph")),
        h("b", { text: KIND_LABEL[r.kind] }),
        h("span", { class: "idf-res-mark", text: r.ok ? "✓" : "✕" }),
        !r.ok && r.reason ? h("span", { class: "idf-res-why", text: failureText(r.kind, r.reason) }) : null)));
      const head = h("div", { class: "idf-done", text: allOk(results) ? doneText(action) : results.some((r) => r.ok) ? "Done on some servers" : "Nothing changed" });
      const ok = on(pillButton("Done", "done", true), close);
      body.append(head, list, h("div", { class: "sheet-actions end" }, ok));
      focus.set(ok);
    }

    function run(req: MatchRequest): void {
      if (busy) return;
      busy = true;
      reset();
      body.appendChild(h("div", { class: "idf-status busy", text: `${runningText(action)} on ${where}…` }));
      void runMatchFor(app, steps, req).then((results) => { busy = false; if (sheet.el.isConnected) showResults(results); });
    }

    // ── confirm (Identify: the picked candidate; Unmatch: the warning) ──
    function confirm(c: MatchCandidate | null): void {
      reset();
      if (c) body.appendChild(candidateCard(c, "pick", false));
      body.appendChild(h("div", { class: "idf-confirm", text: c
        ? `Match “${titleWithYear(title.title, title.year)}” to ${titleWithYear(c.name, c.year)} on ${where}?`
        : `Clear the match of “${titleWithYear(title.title, title.year)}” on ${where}? Its artwork, overview and IMDb / TMDb ids go until you identify it again.` }));
      const cancel = on(pillButton(c ? "Back" : "Cancel", "confirm"), c ? searchStage : close);
      const go = on(pillButton(c ? "Apply" : "Unmatch", "confirm", true), () => run(c ? { action: "identify", candidate: c } : { action: "unmatch" }));
      body.appendChild(h("div", { class: "sheet-actions end" }, cancel, go));
      focus.set(go);
    }

    // ── search (Identify) ──
    let query = defaultQueryText(title);
    let candidates: MatchCandidate[] | null = null;
    let status = "";
    let seq = 0;
    function searchStage(): void {
      reset();
      const f = textField("Title and year, or an IMDb / TMDb id", "q", false, query);
      f.wrap.classList.add("idf-field");
      if (BROWSER_BUILD) applyFieldHints(f.input, fieldHints("Search", "", false, true));
      f.input.addEventListener("input", () => { query = f.input.value; });
      const go = on(pillButton("Search", "q"), () => search());
      wireFields(f.wrap, [f.input], focus, () => search());
      body.append(h("div", { class: "idf-search" }, f.wrap, go),
        h("div", { class: "sheet-hint idf-hint", text: "Title and year, or paste an IMDb / TMDb id (tt0111161 · tmdb:278)." }));
      const st = h("div", { class: "idf-status", text: status });
      body.appendChild(st);
      const list = h("div", { class: "idf-list" });
      (candidates ?? []).forEach((c, i) => list.appendChild(on(candidateCard(c, `c${i}`, true), () => confirm(c))));
      body.appendChild(list);
      const first = list.firstChild as HTMLElement | null;
      focus.set(first ?? f.wrap);
    }
    function search(): void {
      const mine = ++seq;
      candidates = [];
      status = `Searching on ${KIND_LABEL[(steps.filter((s) => s.primary)[0] ?? steps[0] ?? title).kind]}…`;
      searchStage();
      void searchCandidates(app, steps, query).then((r) => {
        if (mine !== seq || !sheet.el.isConnected) return;
        candidates = r.candidates;
        const primary = steps.filter((s) => s.primary)[0];
        status = r.failure && primary ? `${KIND_LABEL[primary.kind]}: ${failureText(primary.kind, r.failure)}` : candidates.length ? "" : "No results. Try another title, the year, or an IMDb / TMDb id.";
        const typing = document.activeElement instanceof HTMLInputElement && body.contains(document.activeElement);
        if (!typing) searchStage();
        else { // keep the keyboard up: only the list and the status change
          const st = body.querySelector(".idf-status");
          if (st) st.textContent = status;
          const list = body.querySelector(".idf-list");
          if (list) { while (list.firstChild) list.removeChild(list.firstChild); candidates.forEach((c, i) => list.appendChild(on(candidateCard(c, `c${i}`, true), () => confirm(c)))); }
        }
      });
    }

    if (action === "identify") search();
    else if (action === "unmatch") confirm(null);
    else run({ action: "refresh" });
    return { onOk(el) { if (!busy) { const fn = handlers.get(el); if (fn) fn(); } } };
  });
  sheet.el.classList.add("idf-layer");
  return sheet;
}

/** A candidate: poster, name, year · source, overview (2 lines). */
function candidateCard(c: MatchCandidate, row: string, focusable: boolean): HTMLElement {
  const poster = h("div", { class: "idf-poster" });
  const src = artUrl(c.poster, 120, 180);
  if (src) {
    const img = new Image();
    img.onload = () => { poster.style.backgroundImage = `url("${src}")`; poster.classList.add("in"); };
    img.src = src;
  }
  const sub = [c.year ? String(c.year) : null, c.source ?? null, ids(c)].filter(Boolean).join("  ·  ");
  const el = h("div", { class: `idf-cand${focusable ? "" : " pick"}` }, poster,
    h("div", { class: "idf-text" }, h("b", { text: c.name }), sub ? h("span", { class: "idf-sub", text: sub }) : null,
      c.overview ? h("p", { class: "idf-ov", text: c.overview }) : null));
  if (focusable) el.setAttribute("data-row", row);
  return el;
}

function ids(c: MatchCandidate): string | null {
  if (c.providerIds.imdb) return c.providerIds.imdb;
  if (c.providerIds.tmdb) return `TMDb ${c.providerIds.tmdb}`;
  if (c.providerIds.tvdb) return `TVDb ${c.providerIds.tvdb}`;
  return null;
}

function runningText(a: MatchAction): string { return a === "identify" ? "Applying" : a === "refresh" ? "Refreshing" : "Unmatching"; }
function doneText(a: MatchAction): string { return a === "identify" ? "Matched" : a === "refresh" ? "Metadata refreshed" : "Unmatched"; }
