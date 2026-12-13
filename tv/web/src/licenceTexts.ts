/** The licence texts (licences.ts), in their own module so the browser build loads them on demand. */
import apache from "./licences/Apache-2.0.txt?raw";
import mit from "./licences/MIT.txt?raw";
import ofl from "./licences/OFL-Manrope.txt?raw";
import type { LicenceId } from "./licences";

export const LICENCE_TEXTS: Record<LicenceId, string> = { "apache-2.0": apache, "ofl-1.1": ofl, mit };
