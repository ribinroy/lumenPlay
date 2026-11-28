const fs = require("fs");
const { concepts, icon, banner } = require("./concepts.js");
const out = process.argv[2];
fs.mkdirSync(out, { recursive: true });
const xml = '<?xml version="1.0" encoding="UTF-8"?>\n';
for (const c of concepts) {
  fs.writeFileSync(`${out}/${c.key}-icon.svg`, xml + icon(c).replace("<svg ", '<svg width="512" height="512" '));
  fs.writeFileSync(`${out}/${c.key}-banner.svg`, xml + banner(c).replace("<svg ", '<svg width="640" height="360" '));
}
const cards = concepts.map((c) => `
  <article class="card">
    <h2>${c.name}</h2>
    <p class="idea">${c.idea}</p>
    <div class="stage">
      <div class="banner">${banner(c)}</div>
      <div class="icons">
        <figure><div class="m circle">${icon(c)}</div><figcaption>ROUND</figcaption></figure>
        <figure><div class="m squircle">${icon(c)}</div><figcaption>SQUIRCLE</figcaption></figure>
        <figure><div class="m small">${icon(c)}</div><figcaption>32 PX</figcaption></figure>
      </div>
    </div>
    <ul class="why">${c.why.map((w) => `<li>${w}</li>`).join("")}</ul>
  </article>`).join("");
const row = concepts.map((c) => `<figure><div class="lb">${banner(c)}</div><figcaption>${c.name}</figcaption></figure>`).join("");
const html = `<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>LumenPlay Icon Concepts</title>
<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=Manrope:wght@300;400;600;700;800&display=swap">
<style>
:root { --bg:#0a0d14; --surface:#121722; --ink:#e8ebf2; --muted:#98a1b3; --line:#232a38; --accent:#ffbf6a; color-scheme: dark; }
* { box-sizing: border-box; }
body { margin:0; background:var(--bg); color:var(--ink); font-family:Manrope, ui-sans-serif, system-ui, sans-serif; line-height:1.5; }
.wrap { max-width:1180px; margin:0 auto; padding:40px max(16px, 3vw) 64px; }
.eyebrow { font-size:12px; font-weight:700; letter-spacing:.12em; text-transform:uppercase; color:var(--accent); }
h1 { margin:6px 0 8px; font-size:clamp(28px,4vw,40px); font-weight:800; letter-spacing:-.02em; }
.lede { margin:0 0 28px; max-width:68ch; color:var(--muted); font-size:15px; }
.grid { display:grid; grid-template-columns:repeat(auto-fill, minmax(min(100%, 540px), 1fr)); gap:18px; }
.card { background:var(--surface); border:1px solid var(--line); border-radius:16px; padding:18px; display:grid; gap:12px; }
.card h2 { margin:0; font-size:19px; font-weight:800; }
.idea { margin:0; color:var(--muted); font-size:14px; }
.stage { background:#05070c; border-radius:12px; padding:16px; display:grid; grid-template-columns:minmax(0,1fr) auto; gap:18px; align-items:center; }
.banner svg { width:100%; max-width:320px; aspect-ratio:16/9; display:block; border-radius:8px; box-shadow:0 8px 22px rgba(0,0,0,.5); }
.icons { display:grid; grid-template-columns:repeat(3,auto); gap:14px; align-items:end; justify-items:center; }
figure { margin:0; display:grid; gap:6px; justify-items:center; }
figcaption { font-size:10.5px; color:#7f889a; letter-spacing:.05em; }
.m { overflow:hidden; } .m svg { width:100%; height:100%; display:block; }
.circle { width:76px; height:76px; border-radius:50%; } .squircle { width:76px; height:76px; border-radius:23%; } .small { width:32px; height:32px; border-radius:50%; }
.why { margin:0; padding-left:18px; font-size:13.5px; display:grid; gap:2px; } .why li::marker { color:var(--accent); }
h3 { margin:36px 0 12px; font-size:20px; font-weight:800; }
.launcher { background:radial-gradient(140% 120% at 0% 0%, #1b2233, #080b11 65%); border-radius:16px; padding:22px 18px; overflow-x:auto; }
.track { display:flex; gap:14px; width:max-content; }
.lb svg { width:208px; height:117px; display:block; border-radius:8px; }
@media (max-width:600px) { .stage { grid-template-columns:1fr; } }
</style></head><body><div class="wrap">
<div class="eyebrow">LumenPlay · app icon · round 2</div>
<h1>Six fresh directions</h1>
<p class="lede">No play triangles this time. Each concept has its own colour world and idea: cinema light, a stack of libraries, a lens, a monogram, a sunrise on a screen, a single source of light. Shown as the 320×180 Android TV banner, the app icon in round and rounded-square masks, and at 32 px.</p>
<div class="grid">${cards}</div>
<h3>Side by side on a launcher row</h3>
<div class="launcher"><div class="track">${row}</div></div>
</div></body></html>`;
fs.writeFileSync(`${out}/index.html`, html);
console.log("built", out);
