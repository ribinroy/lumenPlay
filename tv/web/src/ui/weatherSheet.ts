/**
 * Settings → Display → Weather location (Android settings/WeatherLocationSheet.kt): "Automatic"
 * (found from the internet connection) or a place found by name. Typing searches after
 * WEATHER_LOCATION.debounceMs once minChars letters are in; Enter searches at once and moves to
 * the first result. OK (or a click) on a result saves it and closes; the current choice is
 * marked. Up / Down move between Automatic, the field and the results; OK on the field opens the
 * TV keyboard (as in the other text sheets); Back closes the keyboard, then the sheet.
 */
import { BROWSER_BUILD } from "../buildTarget";
import { applyFieldHints, fieldHints } from "../mobile/settingsNav";
import { placeRow, samePlace, searchable, searchPlaces, WEATHER_LOCATION as T, weatherSearchStatus, type Place } from "../weather";
import { h } from "./dom";
import { glassRow, sideSheet, textField, wireFields, type Sheet } from "./sheet";

export interface WeatherSheetDeps {
  /** The saved place (null = Automatic). */
  saved: Place | null;
  /** Places named like the query ([] when none are found or the search fails). */
  search?: (query: string) => Promise<Place[]>;
  /** Save [p] (null = Automatic); the sheet closes. */
  pick: (p: Place | null) => void;
  onClose?: () => void;
}

export function weatherLocationSheet(host: HTMLElement, d: WeatherSheetDeps): Sheet {
  const search = d.search ?? searchPlaces;
  return sideSheet(host, { title: T.title, subtitle: T.sheetSubtitle, width: 760, onClose: d.onClose }, (body, focus, close) => {
    const auto = glassRow(T.automatic, T.automaticSub, "auto", d.saved === null);
    const f = textField(T.placeholder, "q");
    if (BROWSER_BUILD) applyFieldHints(f.input, fieldHints(T.searchLabel, T.placeholder, false, true)); // phone keyboards
    const status = h("div", { class: "wl-status" });
    const list = h("div", { class: "sheet-list wl-results" });
    body.append(h("div", { class: "sheet-list wl-auto" }, auto), h("div", { class: "sheet-label", text: T.searchLabel.toUpperCase() }), f.wrap, status, list);
    const places = new Map<HTMLElement, Place>();

    let query = "";
    /** The last search's places; null = waiting for / running a search. */
    let results: Place[] | null = [];
    let seq = 0;
    let timer: ReturnType<typeof setTimeout> | null = null;
    /** Enter was pressed: focus the first result once it's there. */
    let jump = false;

    function paint(): void {
      const line = weatherSearchStatus(query, results ? results.length : null);
      while (status.firstChild) status.removeChild(status.firstChild);
      if (line === T.searching) status.appendChild(h("i", { class: "spinner" }));
      if (line) status.appendChild(h("span", { text: line }));
      status.style.display = line ? "" : "none";
      const hadFocus = !!focus.element && list.contains(focus.element);
      places.clear();
      while (list.firstChild) list.removeChild(list.firstChild);
      (searchable(query) && results ? results : []).forEach((p, i) => {
        const [title, sub] = placeRow(p);
        const r = glassRow(title, sub, `res${i}`, samePlace(d.saved, p));
        places.set(r, p);
        list.appendChild(r);
      });
      const first = list.firstChild as HTMLElement | null;
      if (jump && results) { jump = false; if (first) { f.input.blur(); focus.set(first); return; } }
      if (hadFocus) focus.set(first ?? f.wrap); // the row it was on is gone
    }

    function run(delayMs: number): void {
      if (timer) { clearTimeout(timer); timer = null; }
      const mine = ++seq;
      if (!searchable(query)) { results = []; jump = false; paint(); return; }
      results = null;
      paint();
      const q = query.trim();
      timer = setTimeout(() => {
        timer = null;
        void search(q).then((r) => r, () => [] as Place[]).then((r) => {
          if (mine !== seq) return; // a newer query took over
          results = r;
          paint();
        });
      }, delayMs);
    }

    f.input.addEventListener("input", () => { query = f.input.value; jump = false; run(T.debounceMs); });
    // Enter: search now and move to the first result (a TV keyboard's Done / Search key sends it too)
    wireFields(body, [f.input], focus, () => { if (searchable(query)) { jump = true; run(0); } });
    paint();
    focus.set(f.wrap);
    const done = (p: Place | null) => { if (timer) clearTimeout(timer); seq++; close(); d.pick(p); };
    return {
      onOk(el) {
        if (el === auto) { done(null); return; }
        const p = places.get(el);
        if (p) done(p);
      },
    };
  });
}
