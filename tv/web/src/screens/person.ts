/**
 * A cast / crew member, as on Android (person/PersonScreen.kt): Collection's language — the
 * ambient glow, the person's block (face, role + server marks, name, born / died, biography,
 * IMDb · TMDb) and their titles on every server as Home rails (Movies, then Shows; merged across
 * servers, GETs only). Down on Shows the page slides up one row. OK opens a title's Details;
 * Play plays it. Opened from Details' cast tiles and Search's People row.
 */
import { stageW } from "../ui/stage";
import { serverMarks } from "../serverMarks";
import type { App, Screen } from "../app";
import { PlexApi } from "../api/plex";
import { BROWSER_BUILD, BROWSER_OR_TEST } from "../buildTarget";
import { artUrl } from "../artUrl";
import { demoPersonSources } from "../demoBrowse";
import { isMobile } from "../mobile/kit";
import type { MediaItem } from "../model";
import { lifeLine, loadPersonPage, roleLabel, todayIso, type PersonPage, type PersonSource } from "../person";
import type { Action } from "../platform";
import { openPage, personPageKey } from "../pageChain";
import { personRoute } from "../routes";
import type { PersonRef } from "../search";
import { Ambient, DEFAULT_AMBIENT, headerLogo, headerStatus, headerTabs } from "../ui/chrome";
import { h, serverGlyph } from "../ui/dom";
import { Focus } from "../ui/focus";
import { holdOk } from "../ui/hold";
import { scrolledBy, webPointer } from "../ui/pointer";
import { horizontal, wheelMove } from "../ui/wheel";
import { demoUsers } from "../demoHome";
import { detailsScreen } from "./details";
import { dominantColor } from "./ambientColor";
import { card, cardArt } from "./cards";
import { playItem } from "./playItem";
import { openTab } from "./tabs";

const EDGE = 96;
const GAP = 24;
const PORT_H = 250;

/** The signed-in servers (or the demo ones) as person-page sources. */
export function personSourcesFor(app: App): PersonSource[] {
  if (app.demo) return demoPersonSources();
  return app.apis().map((a) => ({
    owns: (ref: PersonRef) => ref.kind === a.kind && ref.serverId === (a instanceof PlexApi ? a.cfg.machineId : a.cfg.serverId),
    findPeople: (name: string) => a.findPeople(name),
    personDetails: (ref: PersonRef) => a.personDetails(ref),
    personTitles: (ref: PersonRef) => a.personTitles(ref),
  }));
}

interface RowView { key: string; titles: MediaItem[]; el: HTMLElement; track: HTMLElement; cards: HTMLElement[]; index: number; scrollX: number }

export function personScreen(app: App, start: PersonRef, scale = 1): Screen {
  const ambient = new Ambient(DEFAULT_AMBIENT);
  const cardH = PORT_H * scale;
  const cardW = Math.round(cardH * (2 / 3) * 10) / 10;
  const shownH = Math.round((cardH - 4) * 10) / 10;
  // Home's row geometry: heading, gap, the cards and room under them (railRowPitch, ×2 px);
  // rows sit [ROW_GAP] further apart (Android: each row is pitch + 12 dp tall)
  const pitch = Math.round(60 + cardH * 0.05 + cardH + 36);
  const ROW_GAP = 24;

  const face = h("div", { class: "pp-face" }, h("span", { text: start.name.charAt(0).toUpperCase() }));
  const marks = h("span", { class: "pp-marks" });
  const life = h("div", { class: "pp-life" });
  const bio = h("div", { class: "pp-bio", text: "Loading…" });
  const links = h("div", { class: "pp-links" });
  // phones: a tap shows the whole biography (mobile/person.css)
  bio.addEventListener("click", () => bio.classList.toggle("open"));
  const head = h("div", { class: "pp-head" }, face,
    h("div", { class: "pp-text" },
      h("div", { class: "pp-source" }, h("span", { text: roleLabel(start) }), marks),
      h("h1", { class: "pp-name", text: start.name }), life, bio, links));
  const msg = h("div", { class: "col-msg pp-msg", text: "Finding their titles…" });
  const rowsEl = h("div", { class: "pp-rows" }, msg);
  const area = h("div", { class: "pp-area" }, rowsEl);
  const page = h("div", { class: "pp-page" }, head, area);
  // the header's servers / clock / Wi-Fi, as on Android (and Details)
  // … with search · settings left of them (Up from the first row)
  const hdr = headerTabs();
  const status = headerStatus(app.demo ? demoUsers() : app.store.servers(), hdr);
  const el = h("div", { class: "screen home person-screen" }, ambient.el, headerLogo(), status.el, page);
  const focus = new Focus(el, (f, fromPointer) => onFocus(f, fromPointer));
  let rows: RowView[] = [];
  let active = 0;
  let alive = true;
  let colorTimer: ReturnType<typeof setTimeout> | undefined;

  setFace(start.photo);
  setMarks([start.kind]);

  function setFace(src: string | undefined): void {
    const url = artUrl(src, 264, 264);
    if (!url) return;
    const img = new Image();
    img.onload = () => { if (!alive) return; face.style.backgroundImage = `url("${url}")`; face.classList.add("photo"); };
    img.src = url;
  }

  function setMarks(kinds: MediaItem["kind"][]): void {
    marks.textContent = "";
    if (!serverMarks()) return; // one server: no marks
    kinds.filter((k, i, a) => a.indexOf(k) === i).forEach((k) => marks.appendChild(serverGlyph(k, "col-mark")));
  }

  function showPage(p: PersonPage): void {
    setMarks(p.refs.map((r) => r.kind));
    if (p.photo && p.photo !== start.photo) setFace(p.photo);
    life.textContent = lifeLine(p, todayIso()) ?? "";
    bio.textContent = p.overview ?? "";
    bio.classList.toggle("empty", !p.overview);
    links.textContent = "";
    p.links.forEach((l, i) => {
      if (i) links.appendChild(h("span", { class: "pp-dot", text: "·" }));
      // browser build: a real link (new tab); on the TV only the label (no browser to open)
      links.appendChild(BROWSER_BUILD ? h("a", { href: l.url, target: "_blank", rel: "noopener noreferrer", text: l.label }) : h("span", { text: l.label }));
    });
    const lists: Array<[string, string, MediaItem[]]> = [["movies", "Movies", p.movies], ["shows", "Shows", p.shows]];
    rows = lists.filter((x) => x[2].length).map(([key, title, titles], r) => {
      const track = h("div", { class: "track", style: `top:${(60 + cardH * 0.05).toFixed(1)}px;height:${shownH}px` });
      const rowEl = h("div", { class: "row", style: `top:${r * (pitch + ROW_GAP)}px;height:${pitch}px` },
        h("div", { class: "row-head" }, h("b", { text: title }), h("span", { text: String(titles.length) })), track);
      const cards = titles.map((t, i) => {
        const c = card(t, `person-${key}`, false, cardW, shownH, Math.min(i, 6) * 30);
        track.appendChild(c);
        return c;
      });
      rowsEl.appendChild(rowEl);
      return { key, titles, el: rowEl, track, cards, index: -1, scrollX: 0 };
    });
    // the rails start under the block, however tall the biography made it (TV layout)
    if (!(BROWSER_BUILD && isMobile()) && head.offsetHeight) area.style.top = `${Math.max(432, head.offsetTop + head.offsetHeight + 28)}px`; // Android: 14 dp
    if (!rows.length) { msg.textContent = `No titles with ${start.name} on your servers`; return; }
    if (msg.parentNode) msg.parentNode.removeChild(msg);
    setActive(0);
    focus.set(rows[0].cards[0]);
  }

  function setActive(r: number): void {
    active = r;
    rows.forEach((v, i) => v.el.classList.toggle("active", i === r));
    // mobile: one scrolling page, nothing slides
    if (BROWSER_BUILD && isMobile()) return;
    page.style.transform = r > 0 ? `translate3d(0, ${-pitch}px, 0)` : "";
    head.classList.toggle("dim", r > 0);
  }

  function where(f: HTMLElement | null): [number, number] {
    for (let r = 0; r < rows.length; r++) { const i = f ? rows[r].cards.indexOf(f) : -1; if (i >= 0) return [r, i]; }
    return [-1, -1];
  }

  function onFocus(f: HTMLElement, fromPointer = false): void {
    hdr.note(f);
    const [r, i] = where(f);
    if (r < 0) return;
    if (r !== active) setActive(r);
    const v = rows[r];
    v.index = i;
    if (BROWSER_BUILD && isMobile()) return;
    // the focused card rests at the left edge; at the end of the rail the highlight drifts right
    const x = Math.max(0, Math.min(i * (cardW + GAP), content(v) - stageW()));
    if (x !== v.scrollX && !(fromPointer && webPointer())) { v.scrollX = x; v.track.style.transform = `translate3d(${-x}px, 0, 0)`; }
    if (colorTimer) clearTimeout(colorTimer);
    const t = v.titles[i];
    colorTimer = setTimeout(() => {
      void dominantColor(t.key, artUrl(cardArt(t, false), cardW * 1.1, shownH * 1.1), t, app).then((c) => { if (focus.element === f) ambient.set(c); });
    }, 120);
  }

  function content(v: RowView): number { return EDGE * 2 + v.cards.length * cardW + GAP * Math.max(0, v.cards.length - 1); }

  function open(t: MediaItem): void { openPage(app, [t.key].concat((t.versions || []).map((v) => v.key)), () => detailsScreen(app, t, scale)); }

  async function play(item: MediaItem): Promise<void> { await playItem(app, item, routed); }

  void loadPersonPage(personSourcesFor(app), start).then((p) => { if (alive) showPage(p); }, () => {
    if (!alive) return;
    bio.textContent = "";
    msg.textContent = "Couldn't load their titles";
  });

  const routed: Screen = {
    el,
    screensaver: true,
    pageKeys: [personPageKey(start)],
    wheel(dx: number, dy: number, target: Element | null) {
      if (BROWSER_BUILD && isMobile()) return false;
      const v = rows.filter((x) => !!target && x.el.contains(target))[0];
      if (!v || !horizontal(dx, dy)) return true;
      const x = scrolledBy(v.scrollX, dx, content(v) - stageW());
      if (x !== v.scrollX) { v.scrollX = x; wheelMove(v.track, `translate3d(${-x}px, 0, 0)`); }
      return true;
    },
    longPress: (c: HTMLElement) => { const [r, i] = where(c); if (r < 0) return false; open(rows[r].titles[i]); return true; },
    action(a: Action, repeat: boolean) {
      const f = focus.element;
      // the header's search · settings: Left / Right between them, Down back to the titles, OK opens
      const tab = f ? hdr.pills.get(f) : undefined;
      if (f && tab) {
        return hdr.keys(a, focus, tab, () => { const v = rows[active]; if (v && v.cards.length) focus.set(v.cards[Math.max(0, Math.min(v.index, v.cards.length - 1))]); }, (t) => openTab(app, t));
      }
      const [r, i] = where(f);
      if (a === "up" && r <= 0) { focus.set(hdr.entry()); return true; }
      if (a === "left" || a === "right") {
        const next = r >= 0 ? rows[r].cards[i + (a === "left" ? -1 : 1)] : undefined;
        if (next) focus.set(next);
        return true;
      }
      if (a === "up" || a === "down") {
        const to = rows[r + (a === "up" ? -1 : 1)];
        if (r >= 0 && to) focus.set(to.cards[Math.max(0, Math.min(to.index, to.cards.length - 1))]);
        return true;
      }
      if (a === "ok") {
        if (r >= 0 && f) { const t = rows[r].titles[i]; holdOk.press(() => { if (focus.element === f) open(t); }, () => open(t), repeat); }
        return true;
      }
      if ((a === "play" || a === "playpause") && r >= 0) { void play(rows[r].titles[i]); return true; }
      return false;
    },
    destroy() {
      alive = false;
      holdOk.cancel();
      ambient.destroy();
      status.destroy();
      if (colorTimer) clearTimeout(colorTimer);
    },
  };
  if (BROWSER_OR_TEST) routed.route = personRoute(start);
  return routed;
}
