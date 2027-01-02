/** Tiny DOM helpers (no framework: TV browsers are slow, the app stays a few KB). */
type Attrs = Record<string, string | number | boolean | undefined | null | ((e: Event) => void)>;
type Child = Node | string | number | null | undefined | false;

export function h<K extends keyof HTMLElementTagNameMap>(tag: K, attrs: Attrs = {}, ...children: Child[]): HTMLElementTagNameMap[K] {
  const el = document.createElement(tag);
  for (const k of Object.keys(attrs)) {
    const v = attrs[k];
    if (v === undefined || v === null || v === false) continue;
    if (typeof v === "function") el.addEventListener(k.replace(/^on/, "").toLowerCase(), v as EventListener);
    else if (k === "class") el.className = String(v);
    else if (k === "style") el.setAttribute("style", String(v));
    else if (k === "text") el.textContent = String(v);
    else el.setAttribute(k, v === true ? "" : String(v));
  }
  append(el, ...children);
  return el;
}

export function append(el: Element, ...children: Child[]): void {
  for (const c of children) {
    if (c === null || c === undefined || c === false) continue;
    el.appendChild(typeof c === "string" || typeof c === "number" ? document.createTextNode(String(c)) : c);
  }
}

export function clear(el: Element): void { while (el.firstChild) el.removeChild(el.firstChild); }

/** Inline SVG from a path list (24-unit box). */
export function icon(paths: string, cls = "icon"): SVGSVGElement {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("class", cls);
  svg.innerHTML = paths;
  return svg;
}

/** The LumenPlay Spectrum mark (same geometry as res/drawable/logo_mark.xml). */
export function logoMark(cls = "logo"): SVGSVGElement {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "12 12 76 76");
  svg.setAttribute("class", cls);
  svg.innerHTML =
    '<defs><linearGradient id="lp-front" x1="0" y1="36" x2="0" y2="74" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#fff"/><stop offset="1" stop-color="#d9e6ff"/></linearGradient></defs>' +
    '<rect x="20" y="28" width="56" height="38" rx="8" fill="#ffb35c" transform="rotate(-18 50 56)"/>' +
    '<rect x="22" y="30" width="56" height="38" rx="8" fill="#9b7bff" transform="rotate(-9 50 56)"/>' +
    '<rect x="24" y="32" width="56" height="38" rx="8" fill="#38d0e6"/>' +
    '<g transform="rotate(8 50 56)"><rect x="26" y="36" width="56" height="38" rx="8" fill="url(#lp-front)"/>' +
    '<path d="M48.6,49.3 Q48.6,47.5 50.2,48.4 L61,54.3 Q62.1,55 61,55.7 L50.2,61.6 Q48.6,62.5 48.6,60.7 Z" fill="#141b31"/></g>';
  return svg;
}

let gradId = 0;

/** The server mark glyph alone (ServerMark: 20-unit paths — Plex chevron, Jellyfin triangle, Emby disc). */
export function serverGlyph(kind: "plex" | "jellyfin" | "emby", cls = "glyph"): SVGSVGElement {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 20 20");
  svg.setAttribute("class", cls);
  if (kind === "plex") svg.innerHTML = '<path d="M5 2.5H10L15.5 10L10 17.5H5L10.5 10Z" fill="#e5a00d"/>';
  else if (kind === "jellyfin") {
    const id = `jfg${++gradId}`;
    svg.innerHTML = `<defs><linearGradient id="${id}" x1="0" y1="0" x2="20" y2="20" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#aa5cc3"/><stop offset="1" stop-color="#00a4dc"/></linearGradient></defs>` +
      `<path d="M10 2.2C10.8 2.2 11.4 2.6 11.8 3.3L18 14.6C18.7 15.9 17.8 17.4 16.3 17.4H3.7C2.2 17.4 1.3 15.9 2 14.6L8.2 3.3C8.6 2.6 9.2 2.2 10 2.2Z" fill="url(#${id})"/>` +
      '<path d="M10 7.6L13.6 14.2H6.4Z" fill="rgba(11,13,20,.9)"/>';
  } else svg.innerHTML = '<circle cx="10" cy="10" r="7.8" fill="#52b54b"/><path d="M8.2 6.4L14.2 10L8.2 13.6Z" fill="rgba(11,13,20,.9)"/>';
  return svg;
}

/** `.mark-tile` (MarkTile): the server mark on a dark rounded tile; size in px (dp ×2). */
export function markTile(kind: "plex" | "jellyfin" | "emby", size: number): HTMLElement {
  const el = h("span", { class: "mark-tile", style: `width:${size}px;height:${size}px;border-radius:${(size * 0.3).toFixed(1)}px` });
  const g = serverGlyph(kind, "mark-tile-glyph");
  g.setAttribute("style", `width:${(size * 0.53).toFixed(1)}px;height:${(size * 0.53).toFixed(1)}px`);
  el.appendChild(g);
  return el;
}

/**
 * Artwork that appears only once it is fully decoded, then fades / settles in (the box's `.in`
 * transition: opacity 0→1, scale 1.08→1, as Android's PosterCard). TV browsers decode an image
 * while drawing it, so a plain `onload` + background-image shows it filling in top to bottom;
 * `img.decode()` (Chrome 64+; Tizen 5's Chrome 63 falls back to onload) finishes that off the
 * main thread first, and the decoded <img> element itself is what gets shown.
 */
const revealedArt: Record<string, true> = {};
export function revealArt(box: HTMLElement, src: string, done?: (img: HTMLImageElement | null) => void): void {
  // shown before (this session): it is in the browser's cache, so show it without a second fade
  const again = !!revealedArt[src];
  const img = new Image();
  img.alt = "";
  img.draggable = false;
  img.className = "art-img";
  let shown = false;
  const show = () => {
    if (shown) return;
    shown = true;
    revealedArt[src] = true;
    box.appendChild(img);
    if (done) done(img);
    if (again) { box.classList.add("instant", "in"); return; }
    // two frames: the image is laid out at opacity 0 before the fade starts
    requestAnimationFrame(() => requestAnimationFrame(() => box.classList.add("in")));
  };
  img.onload = () => { if (typeof img.decode === "function") img.decode().then(show, show); else show(); };
  // [done](null): the art failed (cards: the gradient fallback)
  if (done) img.onerror = () => { if (!shown) { shown = true; done(null); } };
  img.src = src;
}

/**
 * [src] as [box]'s background once it has loaded. Until then, without one or when it fails: what the
 * stylesheet gives the box (`--g-no-art`), never the picture it showed before.
 */
const wantedArt = new WeakMap<HTMLElement, string>();
export function backArt(box: HTMLElement, src: string | undefined): void {
  wantedArt.set(box, src || "");
  box.style.backgroundImage = "";
  if (!src) return;
  const img = new Image();
  img.onload = () => { if (wantedArt.get(box) === src) box.style.backgroundImage = `url("${src}")`; };
  img.src = src;
}
