// LumenPlay mock — procedural placeholder artwork (no copyrighted posters).
// Every scene is drawn in a 300x300 box and rendered with "slice", so the same scene
// crops cleanly to a 16:9 thumb, a 2:3 poster or a full-bleed backdrop.
(function () {
  let uid = 0;
  function rng(seed) { let s = seed >>> 0 || 1; return () => ((s = (s * 1664525 + 1013904223) >>> 0) / 4294967296); }

  const S = {
    dunes(p, id, r) {
      return `<defs><linearGradient id="sk${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[0]}"/><stop offset=".62" stop-color="${p[1]}"/><stop offset="1" stop-color="${p[2]}"/></linearGradient>
        <radialGradient id="sn${id}"><stop offset="0" stop-color="#FFF4DA"/><stop offset=".35" stop-color="${p[3]}" stop-opacity=".9"/><stop offset="1" stop-color="${p[3]}" stop-opacity="0"/></radialGradient></defs>
        <rect width="300" height="300" fill="url(#sk${id})"/>
        <circle cx="190" cy="128" r="70" fill="url(#sn${id})"/><circle cx="190" cy="128" r="15" fill="#FFF1D6" opacity=".95"/>
        <path d="M0 175 Q70 150 140 168 T300 160 V300 H0Z" fill="${p[4]}" opacity=".85"/>
        <path d="M0 196 Q90 172 170 192 T300 184 V300 H0Z" fill="${p[5]}"/>
        <path d="M-10 230 Q100 196 210 222 T310 214 V300 H-10Z" fill="${p[6]}"/>
        <path d="M120 194 l2 -9 l2 9 z" fill="#140b05"/><circle cx="122" cy="184" r="1.6" fill="#140b05"/>`;
    },
    city(p, id, r) {
      let b = ""; let x = -5;
      while (x < 305) { const w = 10 + r() * 22, h = 40 + r() * 110; b += `<rect x="${x.toFixed(1)}" y="${(240 - h).toFixed(1)}" width="${w.toFixed(1)}" height="${h + 70}" fill="${p[3]}"/>`;
        for (let wy = 240 - h + 6; wy < 236; wy += 7) for (let wx = x + 3; wx < x + w - 3; wx += 5) if (r() < .28) b += `<rect x="${wx.toFixed(1)}" y="${wy.toFixed(1)}" width="1.8" height="2.4" fill="${p[4]}" opacity="${(.5 + r() * .5).toFixed(2)}"/>`;
        x += w + 1.5; }
      return `<defs><linearGradient id="sk${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[0]}"/><stop offset=".7" stop-color="${p[1]}"/><stop offset="1" stop-color="${p[2]}"/></linearGradient></defs>
        <rect width="300" height="300" fill="url(#sk${id})"/><ellipse cx="150" cy="235" rx="190" ry="45" fill="${p[2]}" opacity=".6"/>${b}
        <rect y="238" width="300" height="70" fill="${p[3]}"/><rect y="238" width="300" height="2" fill="${p[4]}" opacity=".35"/>`;
    },
    moon(p, id, r) {
      let st = ""; for (let i = 0; i < 60; i++) st += `<circle cx="${(r() * 300).toFixed(1)}" cy="${(r() * 170).toFixed(1)}" r="${(r() * .9 + .2).toFixed(2)}" fill="#fff" opacity="${(r() * .7 + .2).toFixed(2)}"/>`;
      return `<defs><linearGradient id="sk${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[0]}"/><stop offset="1" stop-color="${p[1]}"/></linearGradient>
        <radialGradient id="mg${id}"><stop offset="0" stop-color="${p[2]}" stop-opacity=".55"/><stop offset="1" stop-color="${p[2]}" stop-opacity="0"/></radialGradient></defs>
        <rect width="300" height="300" fill="url(#sk${id})"/>${st}<circle cx="168" cy="118" r="70" fill="url(#mg${id})"/><circle cx="168" cy="118" r="30" fill="${p[2]}"/>
        <circle cx="158" cy="110" r="6" fill="#000" opacity=".08"/><circle cx="178" cy="128" r="9" fill="#000" opacity=".07"/>
        <path d="M0 200 L40 168 L70 186 L120 140 L160 182 L200 158 L250 190 L300 165 V300 H0Z" fill="${p[3]}"/>
        <path d="M0 228 L60 196 L110 220 L170 186 L230 222 L300 200 V300 H0Z" fill="${p[4]}"/>`;
    },
    hall(p, id, r) {
      return `<defs><linearGradient id="fl${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[2]}"/><stop offset="1" stop-color="${p[3]}"/></linearGradient>
        <radialGradient id="vp${id}" cx=".5" cy=".46"><stop offset="0" stop-color="#fff" stop-opacity=".9"/><stop offset="1" stop-color="#fff" stop-opacity="0"/></radialGradient></defs>
        <rect width="300" height="300" fill="${p[0]}"/>
        <path d="M0 0 L132 126 L132 160 L0 300Z" fill="${p[1]}"/><path d="M300 0 L168 126 L168 160 L300 300Z" fill="${p[1]}" opacity=".82"/>
        <path d="M0 300 L132 160 L168 160 L300 300Z" fill="url(#fl${id})"/><path d="M0 0 L132 126 L168 126 L300 0Z" fill="${p[0]}" opacity=".7"/>
        <rect x="132" y="126" width="36" height="34" fill="${p[4]}"/><circle cx="150" cy="140" r="50" fill="url(#vp${id})" opacity=".35"/>
        <path d="M66 63 L66 228 M234 63 L234 228 M100 96 L100 196 M200 96 L200 196" stroke="#000" stroke-opacity=".12" stroke-width="1.2"/>
        <rect x="146.5" y="146" width="7" height="14" rx="2" fill="#0d1414"/><circle cx="150" cy="143" r="2.6" fill="#0d1414"/>`;
    },
    sea(p, id, r) {
      let w = ""; for (let i = 0; i < 14; i++) { const y = 176 + i * i * .9 + i * 3; w += `<path d="M0 ${y} Q75 ${y - 3} 150 ${y} T300 ${y}" stroke="${p[4]}" stroke-opacity="${(.32 - i * .018).toFixed(2)}" stroke-width="${(0.6 + i * .12).toFixed(2)}" fill="none"/>`; }
      return `<defs><linearGradient id="sk${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[0]}"/><stop offset=".58" stop-color="${p[1]}"/></linearGradient>
        <linearGradient id="se${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[2]}"/><stop offset="1" stop-color="${p[3]}"/></linearGradient>
        <linearGradient id="rf${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[5]}" stop-opacity=".9"/><stop offset="1" stop-color="${p[5]}" stop-opacity="0"/></linearGradient></defs>
        <rect width="300" height="300" fill="url(#sk${id})"/><circle cx="150" cy="160" r="22" fill="${p[5]}"/>
        <rect y="172" width="300" height="130" fill="url(#se${id})"/><path d="M138 172 H162 L178 300 H122Z" fill="url(#rf${id})" opacity=".55"/>${w}
        <path d="M228 212 l10 -26 l2 26 z M226 212 h20 l-3 4 h-15z" fill="#06080c" opacity=".85"/>`;
    },
    forest(p, id, r) {
      let t = "";
      [[150, p[2], .55, 1], [178, p[3], .8, 1.25], [214, p[4], 1, 1.6]].forEach(([y, c, o, s]) => {
        for (let x = -10; x < 310; x += 9 * s + r() * 8) { const h = (26 + r() * 30) * s; t += `<path d="M${x.toFixed(1)} ${(y - h).toFixed(1)} L${(x + 7 * s).toFixed(1)} ${y + 4} L${(x - 7 * s).toFixed(1)} ${y + 4}Z" fill="${c}" opacity="${o}"/>`; }
        t += `<rect x="0" y="${y + 3}" width="300" height="140" fill="${c}" opacity="${o}"/>`;
      });
      return `<defs><linearGradient id="sk${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[0]}"/><stop offset="1" stop-color="${p[1]}"/></linearGradient></defs>
        <rect width="300" height="300" fill="url(#sk${id})"/><circle cx="110" cy="100" r="18" fill="${p[5]}" opacity=".8"/>${t}
        <rect y="120" width="300" height="60" fill="${p[1]}" opacity=".25"/>`;
    },
    portrait(p, id, r) {
      return `<defs><radialGradient id="bg${id}" cx=".62" cy=".36" r=".8"><stop offset="0" stop-color="${p[1]}"/><stop offset="1" stop-color="${p[0]}"/></radialGradient>
        <linearGradient id="rim${id}" x1="1" y1="0" x2="0" y2="0"><stop offset="0" stop-color="${p[3]}"/><stop offset=".3" stop-color="${p[2]}"/></linearGradient></defs>
        <rect width="300" height="300" fill="url(#bg${id})"/>
        <path d="M70 300 C74 238 106 214 136 206 C120 194 112 174 113 150 C114 118 132 98 156 98 C182 98 200 120 199 152 C198 176 190 194 176 206 C206 214 232 240 236 300Z" fill="url(#rim${id})"/>
        <path d="M74 300 C78 241 110 218 139 210 C124 197 117 176 118 152 C119 122 135 104 156 104 C178 104 193 124 193 152 C192 176 184 194 170 208 C198 216 226 242 230 300Z" fill="${p[2]}"/>
        <rect x="0" y="0" width="300" height="300" fill="${p[4] || 'transparent'}" opacity=".18"/>`;
    },
    neon(p, id, r) {
      return `<defs><radialGradient id="g${id}"><stop offset=".55" stop-color="${p[2]}" stop-opacity="0"/><stop offset=".72" stop-color="${p[2]}" stop-opacity=".95"/><stop offset=".8" stop-color="${p[2]}" stop-opacity=".25"/><stop offset="1" stop-color="${p[2]}" stop-opacity="0"/></radialGradient>
        <linearGradient id="fl${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[1]}"/><stop offset="1" stop-color="${p[0]}"/></linearGradient></defs>
        <rect width="300" height="300" fill="${p[0]}"/><rect y="186" width="300" height="120" fill="url(#fl${id})"/>
        <circle cx="150" cy="128" r="62" fill="url(#g${id})"/><ellipse cx="150" cy="232" rx="58" ry="10" fill="${p[2]}" opacity=".22"/>
        <rect x="143" y="150" width="14" height="38" rx="5" fill="#05060a"/><circle cx="150" cy="143" r="6.5" fill="#05060a"/>
        <path d="M0 186 H300" stroke="${p[3]}" stroke-opacity=".45" stroke-width=".8"/>`;
    },
    road(p, id, r) {
      return `<defs><linearGradient id="sk${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[0]}"/><stop offset=".55" stop-color="${p[1]}"/><stop offset="1" stop-color="${p[2]}"/></linearGradient></defs>
        <rect width="300" height="300" fill="url(#sk${id})"/><circle cx="150" cy="150" r="34" fill="${p[3]}" opacity=".9"/>
        <path d="M0 164 L60 150 L90 158 L130 146 L180 156 L220 144 L300 160 V300 H0Z" fill="${p[4]}"/>
        <path d="M0 300 L144 160 L156 160 L300 300Z" fill="${p[5]}"/>
        <path d="M150 166 V178 M150 190 V206 M150 222 V250 M150 270 V300" stroke="${p[3]}" stroke-width="2.4" opacity=".8"/>`;
    },
    planet(p, id, r) {
      let st = ""; for (let i = 0; i < 90; i++) st += `<circle cx="${(r() * 300).toFixed(1)}" cy="${(r() * 300).toFixed(1)}" r="${(r() * .9 + .15).toFixed(2)}" fill="#fff" opacity="${(r() * .8 + .1).toFixed(2)}"/>`;
      return `<defs><radialGradient id="pl${id}" cx=".35" cy=".25"><stop offset="0" stop-color="${p[2]}"/><stop offset=".7" stop-color="${p[1]}"/><stop offset="1" stop-color="${p[0]}"/></radialGradient>
        <radialGradient id="at${id}"><stop offset=".86" stop-color="${p[3]}" stop-opacity="0"/><stop offset=".9" stop-color="${p[3]}" stop-opacity=".7"/><stop offset="1" stop-color="${p[3]}" stop-opacity="0"/></radialGradient></defs>
        <rect width="300" height="300" fill="#03040a"/>${st}<circle cx="190" cy="330" r="190" fill="url(#at${id})"/><circle cx="190" cy="330" r="168" fill="url(#pl${id})"/>
        <circle cx="96" cy="112" r="10" fill="${p[3]}" opacity=".85"/>`;
    },
    snow(p, id, r) {
      return `<defs><linearGradient id="sk${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${p[0]}"/><stop offset="1" stop-color="${p[1]}"/></linearGradient></defs>
        <rect width="300" height="300" fill="url(#sk${id})"/>
        <path d="M-10 210 L70 110 L100 140 L150 76 L210 150 L240 124 L310 200 V300 H-10Z" fill="${p[2]}"/>
        <path d="M150 76 L168 99 L158 96 L150 106 L141 95 L132 100Z M70 110 L82 125 L70 122 L60 126Z" fill="#fff" opacity=".9"/>
        <path d="M-10 236 L90 176 L160 214 L230 180 L310 226 V300 H-10Z" fill="${p[3]}"/>
        <rect y="248" width="300" height="60" fill="${p[4]}"/>`;
    },
    blinds(p, id, r) {
      let s = ""; for (let i = 0; i < 9; i++) s += `<path d="M${40 + i * 30} 0 L${-60 + i * 30} 300 L${-46 + i * 30} 300 L${54 + i * 30} 0Z" fill="${p[2]}" opacity=".16"/>`;
      return `<defs><radialGradient id="bg${id}" cx=".7" cy=".3"><stop offset="0" stop-color="${p[1]}"/><stop offset="1" stop-color="${p[0]}"/></radialGradient></defs>
        <rect width="300" height="300" fill="url(#bg${id})"/>${s}
        <path d="M150 300 C152 252 170 232 192 224 C180 214 174 198 175 180 C176 156 190 142 208 142 C228 142 240 160 239 182 C238 200 232 214 222 224 C246 232 262 254 264 300Z" fill="${p[3]}"/>
        <rect x="0" y="236" width="140" height="6" fill="${p[2]}" opacity=".5"/><rect x="0" y="242" width="150" height="70" fill="${p[3]}" opacity=".7"/>`;
    },
  };

  window.art = function (scene, pal, seed = 7, extra = "") {
    const id = ++uid;
    return `<svg class="art" viewBox="0 0 300 300" preserveAspectRatio="xMidYMid slice" xmlns="http://www.w3.org/2000/svg">${S[scene](pal, id, rng(seed))}
      <rect width="300" height="300" fill="#000" opacity="0" />${extra}</svg>`;
  };

  // simple, non-infringing source marks
  window.plexMark = (size = 10, c = "#E5A00D") =>
    `<svg viewBox="0 0 20 20" width="${size}" height="${size}"><path d="M5 2.5 H10 L15.5 10 L10 17.5 H5 L10.5 10Z" fill="${c}"/></svg>`;
  window.jfMark = (size = 10) => { const id = ++uid; return `<svg viewBox="0 0 20 20" width="${size}" height="${size}"><defs><linearGradient id="jf${id}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#AA5CC3"/><stop offset="1" stop-color="#00A4DC"/></linearGradient></defs>
      <path d="M10 2.2 C10.8 2.2 11.4 2.6 11.8 3.3 L18 14.6 C18.7 15.9 17.8 17.4 16.3 17.4 H3.7 C2.2 17.4 1.3 15.9 2 14.6 L8.2 3.3 C8.6 2.6 9.2 2.2 10 2.2Z" fill="url(#jf${id})"/>
      <path d="M10 7.6 L13.6 14.2 H6.4Z" fill="#0b0d14" opacity=".9"/></svg>`; };
  window.badge = (src) => `<span class="badge">${src === "plex" ? plexMark(9) : jfMark(9)}</span>`;
})();
