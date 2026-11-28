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

/** Server marks (simple brand-coloured glyphs as in the Android app's MarkTile). */
export function serverMark(kind: "plex" | "jellyfin" | "emby", cls = "mark"): HTMLElement {
  const el = h("span", { class: `${cls} mark-${kind}` });
  const paths: Record<string, string> = {
    plex: '<path d="M8 4h4.5l5 8-5 8H8l5-8z" fill="#e5a00d"/>',
    jellyfin: '<defs><linearGradient id="jf" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#aa5cc3"/><stop offset="1" stop-color="#00a4dc"/></linearGradient></defs><path d="M12 3 2.8 19.5h18.4zm0 6.2 4 7.3H8z" fill="url(#jf)" fill-rule="evenodd"/>',
    emby: '<circle cx="12" cy="12" r="9" fill="#52b54b"/><path d="M10 8.2v7.6l6-3.8z" fill="#0b1a0a"/>',
  };
  el.appendChild(icon(paths[kind], "mark-svg"));
  return el;
}
