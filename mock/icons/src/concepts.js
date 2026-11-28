// LumenPlay icon concepts v2. Each concept: bg(u) = full-bleed background for a 100×100 icon,
// mark(u) = the mark drawn in a 100×100 box. u keeps ids unique per instance.
const P = (n) => +n.toFixed(2);
const concepts = [
  { key: "spotlight", name: "Spotlight",
    idea: "A projector cone falls onto a warm pool of light: the moment the film starts.",
    why: ["Cinematic, instantly 'watch something'", "No play symbol, still reads as video", "Warm light on deep indigo stands out on a TV row"],
    bg: (u) => `<defs><radialGradient id="sb${u}" cx=".5" cy=".15" r=".95"><stop offset="0" stop-color="#2a2160"/><stop offset=".6" stop-color="#110d2b"/><stop offset="1" stop-color="#06050f"/></radialGradient></defs><rect width="100" height="100" fill="url(#sb${u})"/>`,
    mark: (u) => `<defs>
        <linearGradient id="sc${u}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#fff6e0" stop-opacity=".95"/><stop offset=".7" stop-color="#ffd59a" stop-opacity=".28"/><stop offset="1" stop-color="#ffb870" stop-opacity="0"/></linearGradient>
        <radialGradient id="sp${u}" cx=".5" cy=".5" r=".5"><stop offset="0" stop-color="#fff3d6"/><stop offset=".45" stop-color="#ffc46e"/><stop offset="1" stop-color="#ff8a5c" stop-opacity="0"/></radialGradient>
        <filter id="sf${u}" x="-50%" y="-50%" width="200%" height="200%"><feGaussianBlur stdDeviation="2.2"/></filter></defs>
      <path d="M 44 16 L 56 16 L 82 76 Q 50 86 18 76 Z" fill="url(#sc${u})"/>
      <ellipse cx="50" cy="78" rx="34" ry="9" fill="url(#sp${u})" filter="url(#sf${u})"/>
      <ellipse cx="50" cy="78" rx="20" ry="4.6" fill="#fff4dc" opacity=".9"/>
      <rect x="40" y="10" width="20" height="9" rx="4.5" fill="#f4f1ff"/>
      <rect x="44" y="18" width="12" height="2.4" rx="1.2" fill="#fff6e0"/>` },

  { key: "stack", name: "Stack",
    idea: "Three screens fanned like cards, the front one lit: all your libraries, one place.",
    why: ["Tells the 'one home for every server' story", "Front card's progress bar = Continue Watching", "Bold silhouette at any size"],
    bg: (u) => `<defs><linearGradient id="kb${u}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#0f3b4a"/><stop offset="1" stop-color="#071820"/></linearGradient></defs><rect width="100" height="100" fill="url(#kb${u})"/>`,
    mark: (u) => `<defs>
        <linearGradient id="kf${u}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#ffb35c"/><stop offset=".55" stop-color="#ff6f7d"/><stop offset="1" stop-color="#c04fd8"/></linearGradient>
        <linearGradient id="ks${u}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#ffffff" stop-opacity=".45"/><stop offset=".5" stop-color="#ffffff" stop-opacity="0"/></linearGradient></defs>
      <g transform="rotate(-16 50 56)"><rect x="22" y="30" width="56" height="38" rx="8" fill="#3fb8c9" opacity=".32"/></g>
      <g transform="rotate(-7 50 56)"><rect x="22" y="31" width="56" height="38" rx="8" fill="#52d1d9" opacity=".55"/></g>
      <g transform="rotate(3 50 56)">
        <rect x="22" y="33" width="56" height="38" rx="8" fill="url(#kf${u})"/>
        <rect x="22" y="33" width="56" height="38" rx="8" fill="url(#ks${u})"/>
        <rect x="30" y="61" width="40" height="3.6" rx="1.8" fill="#ffffff" opacity=".35"/>
        <rect x="30" y="61" width="25" height="3.6" rx="1.8" fill="#ffffff"/>
      </g>` },

  { key: "iris", name: "Iris",
    idea: "Six aperture blades swirl open onto a bright core: the camera lens, letting the light in.",
    why: ["Distinctly cinema, and literally about light", "Rich at large sizes, a crisp spiral when small", "Ownable geometry, not a stock symbol"],
    bg: (u) => `<defs><radialGradient id="ib${u}" cx=".5" cy=".5" r=".75"><stop offset="0" stop-color="#1d1a12"/><stop offset="1" stop-color="#090806"/></radialGradient></defs><rect width="100" height="100" fill="url(#ib${u})"/>`,
    mark: (u) => {
      const R = 38, r = 12, sh = ["#ffd27a", "#ffbf5a", "#f7a64a", "#ee8c45", "#f7a64a", "#ffbf5a"];
      let blades = "";
      for (let i = 0; i < 6; i++) {
        const a0 = (i * 60 - 90) * Math.PI / 180, a1 = ((i + 1) * 60 - 90) * Math.PI / 180, tw = 62 * Math.PI / 180;
        const p0 = [50 + r * Math.cos(a0), 50 + r * Math.sin(a0)], p1 = [50 + r * Math.cos(a1), 50 + r * Math.sin(a1)];
        const q1 = [50 + 60 * Math.cos(a1 + tw), 50 + 60 * Math.sin(a1 + tw)], q0 = [50 + 60 * Math.cos(a0 + tw), 50 + 60 * Math.sin(a0 + tw)];
        blades += `<path d="M ${P(p0[0])} ${P(p0[1])} L ${P(p1[0])} ${P(p1[1])} L ${P(q1[0])} ${P(q1[1])} L ${P(q0[0])} ${P(q0[1])} Z" fill="${sh[i]}" stroke="#1a140a" stroke-width="1.2" stroke-linejoin="round"/>`;
      }
      return `<defs><clipPath id="ic${u}"><circle cx="50" cy="50" r="${R}"/></clipPath>
        <radialGradient id="ig${u}" cx=".5" cy=".5" r=".5"><stop offset="0" stop-color="#ffffff"/><stop offset=".6" stop-color="#fff2cf"/><stop offset="1" stop-color="#ffe0a0"/></radialGradient></defs>
        <g clip-path="url(#ic${u})">${blades}</g>
        <circle cx="50" cy="50" r="${R}" fill="none" stroke="#ffe3a8" stroke-opacity=".55" stroke-width="1.6"/>
        <circle cx="50" cy="50" r="${r - 0.4}" fill="url(#ig${u})"/>`;
    } },

  { key: "ligature", name: "LP ligature",
    idea: "L and P share one stem, drawn as a single bright stroke: the app's initials as one mark.",
    why: ["A monogram nobody else has", "Pairs naturally with the LumenPlay wordmark", "Single stroke stays sharp from banner to notification icon"],
    bg: (u) => `<defs><linearGradient id="lb${u}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#3a1f6e"/><stop offset="1" stop-color="#120a26"/></linearGradient></defs><rect width="100" height="100" fill="url(#lb${u})"/>`,
    mark: (u) => `<defs><linearGradient id="ll${u}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#7cf0ff"/><stop offset=".5" stop-color="#b9a8ff"/><stop offset="1" stop-color="#ff9ad5"/></linearGradient>
        <filter id="lg${u}" x="-30%" y="-30%" width="160%" height="160%"><feGaussianBlur stdDeviation="3"/></filter></defs>
      <g fill="none" stroke-linecap="round" stroke-linejoin="round">
        <path d="M 36 80 L 36 22 L 54 22 A 15 15 0 0 1 54 52 L 36 52 M 36 80 L 70 80" stroke="url(#ll${u})" stroke-width="12" opacity=".55" filter="url(#lg${u})"/>
        <path d="M 36 80 L 36 22 L 54 22 A 15 15 0 0 1 54 52 L 36 52 M 36 80 L 70 80" stroke="url(#ll${u})" stroke-width="10"/>
      </g>` },

  { key: "dawn", name: "Dawn",
    idea: "A sun rises behind the horizon line of a screen: light coming up on your evening.",
    why: ["Warm, friendly, memorable", "The screen frame says TV without a play button", "Sky gradient gives it depth on the launcher"],
    bg: (u) => `<defs><linearGradient id="db${u}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#14123a"/><stop offset="1" stop-color="#2b1238"/></linearGradient></defs><rect width="100" height="100" fill="url(#db${u})"/>`,
    mark: (u) => `<defs>
        <linearGradient id="ds${u}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#2c2a7a"/><stop offset=".55" stop-color="#b8457e"/><stop offset="1" stop-color="#ff9a5a"/></linearGradient>
        <radialGradient id="dn${u}" cx=".5" cy=".55" r=".5"><stop offset="0" stop-color="#fff7d9"/><stop offset=".6" stop-color="#ffd27a"/><stop offset="1" stop-color="#ff9a5a"/></radialGradient>
        <clipPath id="dc${u}"><rect x="16" y="22" width="68" height="50" rx="9"/></clipPath></defs>
      <g clip-path="url(#dc${u})">
        <rect x="16" y="22" width="68" height="50" fill="url(#ds${u})"/>
        <circle cx="50" cy="63" r="17" fill="url(#dn${u})"/>
        <rect x="16" y="62" width="68" height="10" fill="#1b1033"/>
        <rect x="16" y="62" width="68" height="1.6" fill="#ffd9a0" opacity=".9"/>
      </g>
      <rect x="16" y="22" width="68" height="50" rx="9" fill="none" stroke="#f3e9ff" stroke-opacity=".85" stroke-width="3"/>
      <rect x="40" y="76" width="20" height="3.4" rx="1.7" fill="#f3e9ff" opacity=".7"/>` },

  { key: "orb", name: "Orb",
    idea: "A glowing sphere with a thin ring passing in front: lumen as a single source of light.",
    why: ["Minimal and premium, like a flagship app", "One shape, recognisable at 24 px", "Ring hints at orbiting servers around one home"],
    bg: (u) => `<defs><radialGradient id="ob${u}" cx=".5" cy=".45" r=".8"><stop offset="0" stop-color="#16233f"/><stop offset="1" stop-color="#05080f"/></radialGradient></defs><rect width="100" height="100" fill="url(#ob${u})"/>`,
    mark: (u) => `<defs>
        <radialGradient id="oo${u}" cx=".38" cy=".34" r=".72"><stop offset="0" stop-color="#ffffff"/><stop offset=".28" stop-color="#ffe9b8"/><stop offset=".62" stop-color="#ff9b6a"/><stop offset="1" stop-color="#b8337a"/></radialGradient>
        <radialGradient id="oh${u}" cx=".5" cy=".5" r=".5"><stop offset="0" stop-color="#ffb07a" stop-opacity=".55"/><stop offset="1" stop-color="#ff7a7a" stop-opacity="0"/></radialGradient>
        <linearGradient id="or${u}" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#9fd8ff" stop-opacity="0"/><stop offset=".25" stop-color="#cfeaff"/><stop offset=".75" stop-color="#ffffff"/><stop offset="1" stop-color="#9fd8ff" stop-opacity="0"/></linearGradient></defs>
      <circle cx="50" cy="50" r="40" fill="url(#oh${u})"/>
      <path d="M 12 56 A 40 11 -14 0 1 88 44" fill="none" stroke="#9fd8ff" stroke-opacity=".35" stroke-width="2.2"/>
      <circle cx="50" cy="50" r="24" fill="url(#oo${u})"/>
      <path d="M 12 56 A 40 11 -14 0 0 88 44" fill="none" stroke="url(#or${u})" stroke-width="3"/>` },
];
let seq = 0;
const icon = (c) => { const u = ++seq; return `<svg viewBox="0 0 100 100" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">${c.bg(u)}<g transform="translate(5 5) scale(.9)">${c.mark(u)}</g></svg>`; };
const banner = (c) => { const u = ++seq; return `<svg viewBox="0 0 320 180" xmlns="http://www.w3.org/2000/svg" role="img" aria-label="${c.name} banner">
  <g transform="scale(3.2 1.8)">${c.bg(u)}</g>
  <rect width="320" height="180" fill="#000" opacity=".18"/>
  <g transform="translate(12 27) scale(1.26)">${c.mark(u)}</g>
  <text x="146" y="101" fill="#f6f7fb" font-family="Manrope, 'Helvetica Neue', Arial, sans-serif" font-size="31" font-weight="800" letter-spacing="-0.8">Lumen<tspan font-weight="300" fill="#e6e8f1">Play</tspan></text>
</svg>`; };
if (typeof module !== "undefined") module.exports = { concepts, icon, banner };
