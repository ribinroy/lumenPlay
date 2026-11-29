import type { App, Screen } from "../app";
import { h } from "../ui/dom";

export function searchScreen(app: App): Screen {
  void app;
  return { el: h("div", { class: "screen" }), action: () => false };
}
