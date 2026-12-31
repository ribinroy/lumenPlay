/**
 * The player's speed control (OSD → Speed, < / > on a keyboard): what the title plays at, the
 * chip, and the engine kept in step (Android: player/SpeedControl.kt). The maths and the rules are
 * playbackSpeed.ts; the sheet is playerPanels.ts openSpeed. In a Watch together group everyone
 * plays at 1×: the control is dimmed, and only the group's own small corrections ([trim]) reach
 * the engine — never the chip.
 */
import { BROWSER_BUILD } from "../buildTarget";
import type { Engine } from "../engine";
import type { MediaItem } from "../model";
import { platform } from "../platform";
import { RateCheck, speedLabel, speedOffered, speedStep } from "../playbackSpeed";
import type { Chip } from "./playerOsd";

export interface SpeedHost {
  item: MediaItem;
  demo: boolean;
  engine: Engine;
  chip: Chip;
  /** What the title starts at: carried over from the episode before, else 1. */
  start: number;
  notice(text: string): void;
  /** The speed (or whether it can change) is another now: repaint what depends on it. */
  changed(): void;
}

/** Android: PlaybackSpeed.GROUP. */
export const GROUP_SPEED = "Everyone watches at 1× while you watch together";

export type PlayerSpeed = ReturnType<typeof playerSpeed>;

export function playerSpeed(host: SpeedHost) {
  const { engine, chip } = host;
  let offered = host.demo ? host.item.type !== "other" : speedOffered({
    engine: engine.name, platform, browserBuild: BROWSER_BUILD, trailer: host.item.type === "other",
    hasRate: !!engine.setSpeed && "playbackRate" in engine.el,
  });
  let speed = 1;
  let group = false;
  const check = new RateCheck();

  /** Dimmed: say why. True = the speed can't change now. */
  function refused(): boolean {
    if (group) host.notice(GROUP_SPEED);
    return group;
  }
  function set(s: number): void {
    if (!offered || refused()) return;
    if (!host.demo && engine.setSpeed && !engine.setSpeed(s)) { refuse(); return; }
    speed = s;
    check.reset();
    host.changed();
  }
  /** This pipeline doesn't do other speeds: back to 1×, no control. */
  function refuse(): void {
    if (engine.setSpeed) engine.setSpeed(1);
    speed = 1;
    offered = false;
    host.notice("This device can't change the playback speed");
    host.changed();
  }
  if (host.start !== 1) set(host.start);

  return {
    offered: () => offered,
    now: () => speed,
    set,
    refused,
    /** In a group (or not): the user's speed goes back to 1× and stays there. */
    inGroup(on: boolean): void {
      if (on === group) return;
      group = on;
      if (!host.demo) { if (speed !== 1 && engine.setSpeed) engine.setSpeed(1); else if (engine.setRate) engine.setRate(1); }
      speed = 1;
      check.reset();
      host.changed();
    },
    /** The group catches up / slows down by a few percent. */
    trim(rate: number): void { if (group && !host.demo && engine.setRate) engine.setRate(rate); },
    /** < / >: one step, said on screen (the chip may be hidden). */
    step(dir: number): void {
      if (!offered || refused()) return;
      set(speedStep(speed, dir));
      if (offered) host.notice(`Speed ${speedLabel(speed)}`);
    },
    paintChip(): void {
      chip.el.style.display = offered ? "" : "none";
      chip.set(speedLabel(speed), null);
      chip.el.classList.toggle("accent", speed !== 1);
      chip.el.classList.toggle("blocked", group);
    },
    /** A position update; [steady] = playing, not waiting for data, no seek under way (TV browsers: RateCheck). */
    tick(posMs: number, steady: boolean): void {
      if (offered && !host.demo && platform !== "browser" && check.tick(posMs, Date.now(), speed, steady) === false) refuse();
    },
    /** The position jumped (a seek) or stood still (buffering). */
    unsteady(): void { check.reset(); },
  };
}
