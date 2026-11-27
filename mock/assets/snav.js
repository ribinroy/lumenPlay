// Settings left navigation, shared by settings*.html. Usage: snav('servers')
window.snav = function (sel) {
  const I = {
    servers: '<rect x="3.5" y="4" width="17" height="6.5" rx="2"/><rect x="3.5" y="13.5" width="17" height="6.5" rx="2"/><path d="M7 7.25h.01M7 16.75h.01"/>',
    home: '<rect x="3.5" y="4" width="17" height="4.5" rx="1.5"/><rect x="3.5" y="10.5" width="17" height="4" rx="1.5"/><rect x="3.5" y="16.5" width="17" height="3.5" rx="1.5"/>',
    playback: '<rect x="3" y="5" width="18" height="14" rx="3"/><path d="M10 9.2v5.6l4.6-2.8z" fill="currentColor"/>',
    subtitles: '<rect x="3" y="5" width="18" height="14" rx="3"/><path d="M7 11h4M13 11h4M7 15h7"/>',
    sound: '<path d="M4 9.5v5h3.5L12 18.5v-13L7.5 9.5z"/><path d="M15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11"/>',
    about: '<circle cx="12" cy="12" r="8.5"/><path d="M12 11v5.5M12 7.8v.01"/>',
  };
  const N = [['servers', 'Servers'], ['home', 'Home screen'], ['playback', 'Playback'], ['subtitles', 'Subtitles'], ['sound', 'Sound'], ['about', 'About']];
  return `<div class="snav"><div class="hd"><img src="assets/lumen_logo.png"></div>
    <h1>Settings</h1><div class="sub">LumenPlay preferences</div>
    <ul>${N.map(([k, l]) => `<li class="${k === sel ? 'sel' : ''}"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">${I[k]}</svg>${l}</li>`).join('')}</ul>
    <div class="ver">LumenPlay 0.1.0 · up to date</div></div>`;
};
