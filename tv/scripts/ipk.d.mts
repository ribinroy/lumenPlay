// Types for ipk.mjs (imported by tv/web/test/ipk.test.ts)
export interface AppInfo { id: string; version: string; type: string; main: string; title: string; icon: string; [key: string]: unknown }
export interface TarEntry { path: string; dir: boolean; mode: number; data?: Buffer }
export function readAppInfo(appDir: string): AppInfo;
export function tar(entries: TarEntry[], mtime: number): Buffer;
export function ar(members: { name: string; data: Buffer }[], mtime: number): Buffer;
export function buildIpk(opts: { appDir: string; mtime?: number }): { fileName: string; data: Buffer; appInfo: AppInfo; installedSize: number };
export function writeIpk(opts: { appDir: string; outDir: string; mtime?: number }): string;
