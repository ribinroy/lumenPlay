import { vi } from "vitest";

/** Timers, frames and the time of day by hand, so that no check races a real timer on a busy machine. */
export const fakeClock = (): unknown => vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "setInterval", "clearInterval", "requestAnimationFrame", "cancelAnimationFrame", "Date", "performance"] });
/** Lets [ms] of the fake clock go by, with all that falls due on the way and what waits for it. */
export const wait = (ms: number): Promise<unknown> => vi.advanceTimersByTimeAsync(ms);
