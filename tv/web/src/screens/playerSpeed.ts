/**
 * The player's speed control (OSD → Speed, < / > on a keyboard): what the title plays at, the
 * chip, and the engine kept in step (Android: player/SpeedControl.kt). The maths and the rules are
 * playbackSpeed.ts; the sheet is playerPanels.ts openSpeed.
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

export type PlayerSpeed = ReturnType<typeof playerSpeed>;

export function playerSpeed(host: SpeedHost) {
  const { engine, chip } = host;
  const can = (media: MediaInfo | undefined) => host.demo ? host.item.type !== "other" : speedOffered({
    engine: engine.name, platform, browserBuild: BROWSER_BUILD, trailer: host.item.type === "other",
    hasRate: !!engine.setSpeed && "playbackRate" in engine.el, media,
  });
  let offered = can(host.item.media);
  let refused = false;
  let speed = 1;
  const check = new RateCheck();
  const stall = new SpeedStall();

  function set(s: number): void {
    if (!offered) return;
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
    refused = true;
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
      if (offered || refused || !height || host.item.media?.height || host.item.media?.resolution === "4K") return;
      offered = can({ height });
      if (!offered) return;
      if (host.start !== 1) set(host.start); else host.changed();
    },
    now: () => speed,
    set,
    /** < / >: one step, said on screen (the chip may be hidden). */
    step(dir: number): void {
      if (!offered) return;
      set(speedStep(speed, dir));
      if (offered) host.notice(`Speed ${speedLabel(speed)}`);
    },
    paintChip(): void {
      chip.el.style.display = offered ? "" : "none";
      chip.set(speedLabel(speed), null);
      chip.el.classList.toggle("accent", speed !== 1);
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
