/** An image URL for the card / screen: a server's as it is; `?demo` art is drawn on demand at the asked size. */
import { DEMO_BUILD } from "./buildTarget";
import { demoArt } from "./demoArt";

export function artUrl(url: string | undefined, w: number, h: number): string | undefined {
  if (DEMO_BUILD && url && url.indexOf("demo:") === 0) {
    const [kind, slug] = url.slice(5).split("/");
    return demoArt(kind as "poster", slug, Math.round(w), Math.round(h));
  }
  return url;
}
