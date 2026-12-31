/**
 * The player's speed control (OSD → Speed, < / > on a keyboard): what the title plays at, the
 * chip, and the engine kept in step (Android: player/SpeedControl.kt). The maths and the rules are
 * playbackSpeed.ts; the sheet is playerPanels.ts openSpeed. In a Watch together group everyone
 * plays at 1×: the control is dimmed, and only the group's own small corrections ([trim]) reach
 * the engine — never the chip.
 */
import { BROWSER_BUILD } from "../buildTarget";
import type { Engine } from "../engine";
import type { MediaInfo, MediaItem } from "../model";
import { platform } from "../platform";
import { RateCheck, speedLabel, speedOffered, SpeedStall, speedStep } from "../playbackSpeed";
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
  const can = (media: MediaInfo | undefined) => host.demo ? host.item.type !== "other" : speedOffered({
    engine: engine.name, platform, browserBuild: BROWSER_BUILD, trailer: host.item.type === "other",
    hasRate: !!engine.setSpeed && "playbackRate" in engine.el, media,
  });
  let offered = can(host.item.media);
  let givenUp = false; // tried: this pipeline ignores the speed
  let speed = 1;
  let group = false;
  // not on LG: every change of speed makes the TV drop its buffer and load again (seconds at 4K)
  const canTrim = !!engine.setRate && platform !== "webos";
  const check = new RateCheck();
  const stall = new SpeedStall();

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
    givenUp = true;
    host.notice("This device can't change the playback speed");
    host.changed();
  }
  /** Stuck at this speed (TV pipelines): 1× and a seek to where it stands get it going again. */
  function giveUp(): void {
    set(1);
    engine.seek(engine.positionMs());
    host.notice("Back to 1×: this video can't play at another speed here");
  }
  if (host.start !== 1) set(host.start);

  return {
    offered: () => offered,
    /** The first frames: a title that came without its picture's size (an LG TV asks) has one now. */
    playing(): void {
      const height = (engine.el as Partial<HTMLVideoElement>).videoHeight;
      if (offered || givenUp || !height || host.item.media?.height || host.item.media?.resolution === "4K") return;
      offered = can({ height });
      if (!offered) return;
      if (host.start !== 1 && !group) set(host.start); else host.changed();
    },
    now: () => speed,
    set,
    refused,
    /** In a group (or not): the user's speed goes back to 1× and stays there. */
    inGroup(on: boolean): void {
      if (on === group) return;
      group = on;
      if (!host.demo) { if (speed !== 1 && engine.setSpeed) engine.setSpeed(1); else if (canTrim) engine.setRate!(1); }
      speed = 1;
      check.reset();
      host.changed();
    },
    /** The group catches up / slows down by a few percent. */
    trim(rate: number): void { if (group && !host.demo && canTrim) engine.setRate!(rate); },
    /** Whether [trim] works here; if not, the group is caught up with by a seek. */
    canTrim,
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
    /** Waiting for data, or playing again; false on leaving. */
    waiting(on: boolean): void { stall.waiting(on && platform !== "browser" && !host.demo, speed, giveUp); },
  };
}
