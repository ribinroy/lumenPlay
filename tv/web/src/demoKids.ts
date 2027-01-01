import { KIDS_AGES } from "./kids";
import { KIDS_KEY, memoryKids, useKids } from "./kidsState";

/** The demo's PIN, 1234 (few rounds: nothing to protect). */
const DEMO_PIN = "pbkdf2-sha256$1000$000102030405060708090a0b0c0d0e0f$2240ea2a22754a3c4610356ef8e4d7acf25af2ac3d2d11866de97a8b7812c52c";

/** `?demo&kids=12`: the demo in Kids up to 12 (PIN 1234); `&kidsoff`: set up, not started; `&unrated`: unrated titles shown. */
export function demoKids(params: URLSearchParams): void {
  const kv = memoryKids();
  const age = Number(params.get("kids"));
  if (params.get("kids") && KIDS_AGES.indexOf(age) >= 0) {
    kv.setItem(KIDS_KEY, JSON.stringify({ maxAge: age, showUnrated: params.has("unrated"), pin: DEMO_PIN, active: !params.has("kidsoff") }));
  }
  useKids(kv);
}
