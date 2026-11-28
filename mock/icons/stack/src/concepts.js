// Stack variations: fanned screens = libraries from every service, front screen = the player.
const play = (cx, cy, s, fill) => { // rounded play triangle centred on (cx, cy)
  const w = s * 0.9, x0 = cx - w * 0.4, r = s * 0.12;
  return `<path d="M ${x0} ${cy - s/2 + r} Q ${x0} ${cy - s/2} ${x0 + r*0.9} ${cy - s/2 + r*0.5} L ${x0 + w - r*0.7} ${cy - r*0.4} Q ${x0 + w} ${cy} ${x0 + w - r*0.7} ${cy + r*0.4} L ${x0 + r*0.9} ${cy + s/2 - r*0.5} Q ${x0} ${cy + s/2} ${x0} ${cy + s/2 - r} Z" fill="${fill}"/>`;
};
const card = (x, y, w, h, rot, fill, extra = "", r = 8) =>
  `<g transform="rotate(${rot} 50 56)"><rect x="${x}" y="${y}" width="${w}" height="${h}" rx="${r}" fill="${fill}"/>${extra}</g>`;
const bgLin = (u, a, b) => `<defs><linearGradient id="b${u}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="${a}"/><stop offset="1" stop-color="${b}"/></linearGradient></defs><rect width="100" height="100" fill="url(#b${u})"/>`;
const sunset = (u, id) => `<linearGradient id="${id}${u}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#ffb35c"/><stop offset=".55" stop-color="#ff6f7d"/><stop offset="1" stop-color="#c04fd8"/></linearGradient>`;
const shine = (u) => `<linearGradient id="sh${u}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#ffffff" stop-opacity=".42"/><stop offset=".5" stop-color="#ffffff" stop-opacity="0"/></linearGradient>`;

const concepts = [
  { key: "classic-play", name: "Classic + play",
    idea: "The Stack you liked, with a play glyph on the lit front screen and its resume bar.",
    why: ["Closest to the original", "Play glyph makes 'video player' explicit", "Teal back cards = other libraries"],
    bg: (u) => bgLin(u, "#0f3b4a", "#071820"),
    mark: (u) => `<defs>${sunset(u, "f")}${shine(u)}</defs>
      ${card(22, 30, 56, 38, -16, "#3fb8c9", "", 8).replace('fill="#3fb8c9"', 'fill="#3fb8c9" opacity=".32"')}
      ${card(22, 31, 56, 38, -7, "#52d1d9").replace('fill="#52d1d9"', 'fill="#52d1d9" opacity=".55"')}
      ${card(22, 33, 56, 38, 3, `url(#f${u})`, `<rect x="22" y="33" width="56" height="38" rx="8" fill="url(#sh${u})"/>${play(50, 49, 15, "#ffffff")}<rect x="30" y="62" width="40" height="3.4" rx="1.7" fill="#ffffff" opacity=".35"/><rect x="30" y="62" width="24" height="3.4" rx="1.7" fill="#ffffff"/>`)}` },

  { key: "spectrum", name: "Spectrum",
    idea: "Each card behind is a different service colour (amber, violet, cyan), the front one is clean glass with a dark play.",
    why: ["Reads as 'many services' at a glance", "Neutral colours, no service logos", "Front glass card looks like the app's panels"],
    bg: (u) => bgLin(u, "#141b31", "#070a14"),
    mark: (u) => `<defs><linearGradient id="g${u}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#ffffff"/><stop offset="1" stop-color="#d9e6ff"/></linearGradient></defs>
      ${card(20, 28, 56, 38, -18, "#ffb35c")}
      ${card(22, 30, 56, 38, -9, "#9b7bff")}
      ${card(24, 32, 56, 38, 0, "#38d0e6")}
      ${card(26, 36, 56, 38, 8, `url(#g${u})`, play(54, 55, 15, "#141b31"))}` },

  { key: "fan", name: "Fan",
    idea: "Three screens fanned from one point like a hand of cards, the centre one playing.",
    why: ["Symmetric, very balanced silhouette", "Strong at 32 px", "Feels like choosing from your collection"],
    bg: (u) => bgLin(u, "#123c3f", "#061719"),
    mark: (u) => `<defs>${sunset(u, "f")}${shine(u)}</defs>
      <g transform="rotate(-22 50 88)"><rect x="31" y="26" width="38" height="52" rx="8" fill="#4fd1c5" opacity=".55"/></g>
      <g transform="rotate(22 50 88)"><rect x="31" y="26" width="38" height="52" rx="8" fill="#7a9cff" opacity=".55"/></g>
      <rect x="31" y="22" width="38" height="54" rx="8" fill="url(#f${u})"/><rect x="31" y="22" width="38" height="54" rx="8" fill="url(#sh${u})"/>
      ${play(50, 46, 14, "#ffffff")}
      <rect x="37" y="66" width="26" height="3.2" rx="1.6" fill="#ffffff" opacity=".35"/><rect x="37" y="66" width="15" height="3.2" rx="1.6" fill="#ffffff"/>` },

  { key: "depth", name: "Depth",
    idea: "Screens recede into the distance like a carousel, the nearest one lit and playing.",
    why: ["Sense of a deep library behind", "Echoes the app's Home rows", "Front card big and clear"],
    bg: (u) => bgLin(u, "#1a1640", "#08071a"),
    mark: (u) => `<defs>${sunset(u, "f")}${shine(u)}</defs>
      <rect x="36" y="14" width="40" height="26" rx="6" fill="#6f7bff" opacity=".32"/>
      <rect x="29" y="22" width="48" height="31" rx="7" fill="#8a8dff" opacity=".55"/>
      <rect x="18" y="34" width="64" height="42" rx="9" fill="url(#f${u})"/><rect x="18" y="34" width="64" height="42" rx="9" fill="url(#sh${u})"/>
      ${play(50, 53, 16, "#ffffff")}
      <rect x="27" y="67" width="46" height="3.6" rx="1.8" fill="#ffffff" opacity=".35"/><rect x="27" y="67" width="27" height="3.6" rx="1.8" fill="#ffffff"/>` },

  { key: "continue", name: "Continue",
    idea: "Three cards stacked like rows, each with its own resume bar: carry on from any service.",
    why: ["Continue Watching is the app's heart", "Different bar lengths tell the story", "Calm, very 'TV app'"],
    bg: (u) => bgLin(u, "#0e2f3c", "#061219"),
    mark: (u) => `<defs>${sunset(u, "f")}${shine(u)}</defs>
      <rect x="26" y="14" width="48" height="22" rx="6" fill="#2f8fa3" opacity=".55"/><rect x="31" y="30" width="22" height="2.6" rx="1.3" fill="#ffffff" opacity=".7"/>
      <rect x="22" y="28" width="56" height="26" rx="7" fill="#3fb8c9" opacity=".8"/><rect x="28" y="47" width="34" height="2.8" rx="1.4" fill="#ffffff" opacity=".85"/>
      <rect x="18" y="44" width="64" height="38" rx="9" fill="url(#f${u})"/><rect x="18" y="44" width="64" height="38" rx="9" fill="url(#sh${u})"/>
      ${play(50, 60, 14, "#ffffff")}
      <rect x="26" y="73" width="48" height="3.4" rx="1.7" fill="#ffffff" opacity=".35"/><rect x="26" y="73" width="18" height="3.4" rx="1.7" fill="#ffffff"/>` },

  { key: "merge", name: "Merge",
    idea: "Two outlined screens slide in behind one solid screen: every service, one player.",
    why: ["Literally 'merged into one'", "Light outlines keep it airy", "Strong single focal point"],
    bg: (u) => bgLin(u, "#1b1430", "#0a0714"),
    mark: (u) => `<defs>${sunset(u, "f")}${shine(u)}</defs>
      <rect x="10" y="28" width="52" height="36" rx="8" fill="none" stroke="#ffb35c" stroke-width="3" opacity=".85"/>
      <rect x="38" y="28" width="52" height="36" rx="8" fill="none" stroke="#38d0e6" stroke-width="3" opacity=".85"/>
      <rect x="22" y="38" width="56" height="38" rx="8" fill="url(#f${u})"/><rect x="22" y="38" width="56" height="38" rx="8" fill="url(#sh${u})"/>
      ${play(50, 55, 15, "#ffffff")}
      <rect x="30" y="67" width="40" height="3.4" rx="1.7" fill="#ffffff" opacity=".35"/><rect x="30" y="67" width="23" height="3.4" rx="1.7" fill="#ffffff"/>` },

  { key: "glass", name: "Glass",
    idea: "A frosted glass front screen with colourful screens glowing through from behind.",
    why: ["Most premium, matches the app's glass UI", "Colour without noise", "Glowing play is the focal point"],
    bg: (u) => bgLin(u, "#0b1d2c", "#05080f"),
    mark: (u) => `<defs><filter id="bl${u}" x="-30%" y="-30%" width="160%" height="160%"><feGaussianBlur stdDeviation="2.6"/></filter>
        <linearGradient id="gl${u}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#ffffff" stop-opacity=".34"/><stop offset="1" stop-color="#ffffff" stop-opacity=".12"/></linearGradient></defs>
      <g filter="url(#bl${u})">${card(18, 26, 40, 32, -14, "#ff8a5c")}${card(44, 24, 38, 32, 10, "#8f6bff")}${card(30, 52, 40, 24, 0, "#2fd0c8")}</g>
      <rect x="20" y="32" width="60" height="42" rx="10" fill="url(#gl${u})" stroke="#ffffff" stroke-opacity=".55" stroke-width="1.4"/>
      ${play(50, 51, 16, "#ffffff")}
      <rect x="30" y="64" width="40" height="3.2" rx="1.6" fill="#ffffff" opacity=".3"/><rect x="30" y="64" width="22" height="3.2" rx="1.6" fill="#ffffff"/>` },

  { key: "mono", name: "Mono",
    idea: "The stack as clean single-colour outlines: the version for notifications and small spaces.",
    why: ["Works in one colour (Android monochrome icons)", "Crisp at 24 px", "Pairs with any of the colour versions"],
    bg: (u) => bgLin(u, "#0f3b4a", "#071820"),
    mark: (u) => `<g fill="none" stroke="#ffffff" stroke-width="4" stroke-linejoin="round">
        <g transform="translate(-9 -11) rotate(-12 50 56)" opacity=".45"><rect x="24" y="31" width="52" height="36" rx="8"/></g>
        <g transform="translate(-4.5 -5.5) rotate(-5 50 56)" opacity=".75"><rect x="24" y="32" width="52" height="36" rx="8" fill="#0f3b4a"/></g>
        <g transform="rotate(3 50 56)"><rect x="24" y="34" width="52" height="36" rx="8" fill="#0f3b4a"/></g></g>
      <g transform="rotate(3 50 56)">${play(50, 52, 14, "#ffffff")}</g>` },
];
let seq = 0;
const icon = (c) => { const u = ++seq; return `<svg viewBox="0 0 100 100" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">${c.bg(u)}<g transform="translate(5 5) scale(.9)">${c.mark(u)}</g></svg>`; };
const banner = (c) => { const u = ++seq; return `<svg viewBox="0 0 320 180" xmlns="http://www.w3.org/2000/svg" role="img" aria-label="${c.name} banner">
  <g transform="scale(3.2 1.8)">${c.bg(u)}</g><rect width="320" height="180" fill="#000" opacity=".15"/>
  <g transform="translate(12 27) scale(1.26)">${c.mark(u)}</g>
  <text x="146" y="101" fill="#f6f7fb" font-family="Manrope, 'Helvetica Neue', Arial, sans-serif" font-size="31" font-weight="800" letter-spacing="-0.8">Lumen<tspan font-weight="300" fill="#e6e8f1">Play</tspan></text></svg>`; };
module.exports = { concepts, icon, banner };
