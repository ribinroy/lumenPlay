/**
 * Settings → Display → Time zone (Android settings/TimeZonePicker.kt): Automatic, then the main
 * cities from west to east, each with its offset and time now. In the browser a field above finds
 * every zone the browser knows; TVs and older browsers have the list alone.
 */
import { BROWSER_BUILD } from "../buildTarget";
import { applyFieldHints, fieldHints } from "../mobile/settingsNav";
import { formatTime } from "../prefs";
import { allZones, AUTOMATIC, cityZones, deviceZone, MIN_CHARS, placeLabel, searchZones, ZONE_TEXT as T, zoneDetail, zoneOffset } from "../timeZone";
import { h } from "./dom";
import { glassRow, optionSheet, sideSheet, textField, wireFields, type Sheet, type SheetOption } from "./sheet";

export function timeZoneSheet(host: HTMLElement, title: string, subtitle: string | null, picked: string, clock: string, onPick: (id: string) => void, onClose?: () => void): Sheet {
  const now = Date.now();
  const option = (id: string): SheetOption => ({
    id, label: id === AUTOMATIC ? T.automatic : placeLabel(id) ?? id,
    sub: zoneDetail(id, deviceZone(), zoneOffset(now, id), formatTime(new Date(now), clock, id)),
  });
  const main = [AUTOMATIC, picked].concat(cityZones(now)).filter((id, i, a) => a.indexOf(id) === i);
  const all = BROWSER_BUILD ? allZones() : [];
  if (!all.length) return optionSheet(host, title, subtitle, main.map(option), [picked], onPick, onClose);
  return sideSheet(host, { title, subtitle, width: 660, onClose }, (body, focus, close) => {
    const f = textField(T.placeholder, "q");
    applyFieldHints(f.input, fieldHints(T.searchLabel, T.placeholder, false, true)); // phone keyboards
    const list = h("div", { class: "sheet-list" });
    body.append(h("div", { class: "sheet-label first", text: T.searchLabel.toUpperCase() }), f.wrap, list);
    const ids = new Map<HTMLElement, string>();
    const paint = (): void => {
      const q = f.input.value.trim();
      const found = q.length < MIN_CHARS ? main : searchZones(q, all);
      ids.clear();
      list.textContent = "";
      found.map(option).forEach((o, i) => { const r = glassRow(o.label, o.sub, `opt${i}`, o.id === picked); ids.set(r, o.id); list.appendChild(r); });
      if (!found.length) list.appendChild(h("div", { class: "wl-status" }, h("span", { text: T.noMatch })));
    };
    f.input.addEventListener("input", paint);
    // Enter: on to the first result
    wireFields(body, [f.input], focus, () => { const r = ids.keys().next().value; if (r) focus.set(r); });
    paint();
    ids.forEach((id, r) => { if (id === picked) focus.set(r); });
    return { onOk(el) { const id = ids.get(el); if (id !== undefined) { close(); onPick(id); } } };
  });
}
