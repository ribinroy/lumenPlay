/** [host] in the colour of what plays: the cover's, as dark as the text over it needs; another song's fades in over it. */
import { dominantColor } from "../screens/ambientColor";
import { h } from "../ui/dom";
import { BAR, rgbOf, tame } from "./contrast";
import { artSrc } from "./parts";

export function coverTint(host: HTMLElement): (art: string | undefined) => void {
  let tint = h("i", { class: "mu-bar-tint on" }), tinted = "";
  host.insertBefore(tint, host.firstChild);
  return (art) => {
    if (tinted === (art || "")) return;
    const key = tinted = art || "";
    void dominantColor(`music:${key}`, artSrc(art, 240)).then((hex) => {
      if (tinted !== key) return;
      const was = tint;
      tint = h("i", { class: "mu-bar-tint", style: `--mu-tint:${rgbOf(tame(hex, BAR)).join(", ")}` });
      host.insertBefore(tint, host.firstChild);
      void tint.offsetWidth;
      tint.classList.add("on");
      was.classList.remove("on");
      setTimeout(() => { if (was.parentNode) was.parentNode.removeChild(was); }, 700);
    });
  };
}
