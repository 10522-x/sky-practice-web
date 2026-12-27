// Bespoke Sky: Children of the Light (光遇) 23-Instrument Minimalist Silhouette SVG Icons
// All icons use 24x24 viewBox and currentColor so they inherit accent/theme colors cleanly at any DPI.

export const SKY_INSTRUMENT_ICONS = Object.freeze({
  // 1. 经典钢琴 — upright Sky piano silhouette
  piano:
    '<rect x="4" y="4" width="16" height="14" rx="1.8" />' +
    '<path d="M4 12.5h16M7 18v2.5M17 18v2.5M8 12.5v3M11 12.5v3M14 12.5v3M16.5 12.5v3" />',

  // 2. 音乐厅大钢琴 — propped grand lid + curved body + legs
  "grand-piano":
    '<path d="M4 13V9.5L15 4l5 2.4-4.5 3.6" />' +
    '<path d="M4 13h15.5c.8 0 1.5.7 1.5 1.5V16c0 1.1-.9 2-2 2H6c-1.1 0-2-.9-2-2v-3Z" />' +
    '<path d="M6.5 18v2.5M18 18v2.5M12 18v2M7 13v2.4M10 13v2.4M13 13v2.4M16 13v2.4" />',

  // 3. 凛冬高音钢琴 — Sky piano keys crowned with a 4-point ice crystal star
  "winter-piano":
    '<path d="M12 2.2 13.3 5.7 16.8 7 13.3 8.3 12 11.8 10.7 8.3 7.2 7 10.7 5.7Z" fill="currentColor" fill-opacity="0.22" />' +
    '<rect x="4" y="13" width="16" height="7" rx="1.5" />' +
    '<path d="M8 13v3.5M12 13v3.5M16 13v3.5" />',

  // 4. 木质卡林巴 — rounded wooden box, soundhole & 5 graduated metal tines
  kalimba:
    '<rect x="5" y="4" width="14" height="16.5" rx="2.8" />' +
    '<path d="M5.5 7.5h13" />' +
    '<path d="M8 7.5v4.5M10 7.5v6M12 7.5v7M14 7.5v6M16 7.5v4.5" />' +
    '<circle cx="12" cy="16.8" r="1.6" />',

  // 5. 清脆木琴 — graduated xylophone bars + rails + mallet
  xylophone:
    '<path d="M4 7.5h16M4 16.5h16" stroke-opacity="0.45" />' +
    '<path d="M5 5v14M8.5 6v12M12 7v10M15.5 8v8M19 9v6" stroke-width="2" />' +
    '<path d="M13 4.5 20.5 12" stroke-opacity="0.7" />' +
    '<circle cx="20.5" cy="12" r="1.3" fill="currentColor" stroke="none" />',

  // 6. 星空音乐盒 — wind-up box with open lid, side crank & floating star
  "music-box":
    '<path d="M4.5 11.5h11.5v8a1.5 1.5 0 0 1-1.5 1.5H6a1.5 1.5 0 0 1-1.5-1.5v-8Z" />' +
    '<path d="M4.5 11.5 6.8 6.5h9.2v5" />' +
    '<path d="M16 15.5h3.5v-3" />' +
    '<circle cx="19.5" cy="12" r="1" fill="currentColor" stroke="none" />' +
    '<path d="M11 2.2 11.6 3.9 13.3 4.5 11.6 5.1 11 6.8 10.4 5.1 8.7 4.5 10.4 3.9Z" fill="currentColor" stroke="none" />',

  // 7. 空灵竖琴 — iconic Sky crescent arched frame harp + strings
  harp:
    '<path d="M6.5 20V5.2c3-1.4 6.2.4 9.5-.8 2.4-.8 3.6 1 2.8 4.2-.8 3.4-3.6 7.4-8.3 11.4H6.5Z" />' +
    '<path d="M5 20h7.5M9.5 5.4V18.8M12.5 5.6V16.8M15.5 5.1V13.8" />',

  // 8. 民谣吉他 — classic acoustic figure-8 body, soundhole & diagonal neck
  guitar:
    '<path d="M15.2 8.8 19.4 4.6l1.4-1.4-1.8-.8-1.4 1.4-4.2 4.2" />' +
    '<path d="M13.8 8.2c-1.8-1-3.8-.2-4.6 1.4-.5 1-1.5 1.2-2.6 1.5-2 .6-3.2 2.7-2.6 5 .6 2.5 3.1 4.2 5.6 3.7 2.1-.4 3.2-2 3.7-3.6.3-1 .8-1.8 1.8-2.3 1.5-.8 2.1-2.8 1-4.4a3 3 0 0 0-2.3-1.3Z" />' +
    '<circle cx="9.6" cy="14.4" r="1.5" />',

  // 9. 尤克里里 — compact rounded island ukulele
  ukulele:
    '<path d="M14.5 9.5 18.6 5.4l1.2-1.8-1.8-.6-1.4 1.4-4 4" />' +
    '<path d="M13 8.8c-1.4-.7-3-.1-3.7 1.2-.5.8-1.2 1-2.1 1.4-1.7.7-2.5 2.6-1.9 4.5.7 2.1 2.9 3.3 5 2.7 1.8-.5 2.7-1.9 3.1-3.2.3-.9.7-1.5 1.4-2 1.2-.8 1.5-2.5.4-3.7a2.4 2.4 0 0 0-2.2-.9Z" />' +
    '<circle cx="9.8" cy="14.5" r="1.2" />',

  // 10. 国风琵琶 — pear-shaped Chinese lute with curved top headstock & frets
  pipa:
    '<path d="M12 6.8V3.8c0-1.1-.8-1.8-2-1.6l-1.2.4" />' +
    '<path d="M12 6.8c2 2.2 4.8 5.2 4.8 8.7 0 3.1-2.1 5.3-4.8 5.3s-4.8-2.2-4.8-5.3c0-3.5 2.8-6.5 4.8-8.7Z" />' +
    '<path d="M10.4 9.5h3.2M9.8 12h4.4M10 17.5h4M12 6.8v10.7" />',

  // 11. 电吉他 — sleek double-cutaway solid-body electric guitar
  "electric-guitar":
    '<path d="M14.5 9.5 19.8 4.2l1.2-.4-.4-1.6-2 .6-5.3 5.3" />' +
    '<path d="M13.2 8.2 10.6 7l-1.8 2.2 1.1 1.3-4.5 2.8c-1.3.9-1.6 2.8-.5 4.3l1.7 2c1.2 1.3 3.2 1.4 4.5.2l4.4-4.1.6-2.8-1.6-1.2 1.5-1.4-2.8-2.1Z" />' +
    '<path d="M8.5 15.8 11.2 13.1M10.2 17.5 12.9 14.8" />',

  // 12. 清越长笛 — diagonal transverse flute tube with tone holes
  flute:
    '<path d="M4 18.5 18.8 3.7a1.5 1.5 0 0 1 2.1 2.1L6.1 20.6A1.5 1.5 0 0 1 4 18.5Z" />' +
    '<circle cx="16.5" cy="7.5" r="0.8" fill="currentColor" stroke="none" />' +
    '<circle cx="13.5" cy="10.5" r="0.8" fill="currentColor" stroke="none" />' +
    '<circle cx="10.8" cy="13.2" r="0.8" fill="currentColor" stroke="none" />' +
    '<circle cx="8.2" cy="15.8" r="0.8" fill="currentColor" stroke="none" />',

  // 13. 森林排箫 — 5 stepped bamboo pipes bound by horizontal crossband
  panflute:
    '<path d="M5.5 4.5v15M8.8 5.5v13M12 6.5v11M15.2 7.8v8.4M18.5 9v6" stroke-width="2" />' +
    '<path d="M4 11.2c4.5 1 11.5 1 16 0" />' +
    '<path d="M4 14.2c4.5.8 11.5.8 16 0" stroke-opacity="0.6" />',

  // 14. 温润陶笛 — teardrop curved ocarina with mouthpiece & finger dots
  ocarina:
    '<path d="M5.2 13.6C5 9 9.5 5.4 15.6 6.2c3.2.4 4.8 3.2 3.4 6.2-1.5 3.2-5.4 4.8-9.2 4.4l-2.6 2.8-2-1.6 1.8-2.1c-1.1-.6-1.7-1.4-1.8-2.3Z" />' +
    '<circle cx="11.2" cy="11.2" r="0.9" fill="currentColor" stroke="none" />' +
    '<circle cx="14.2" cy="10.2" r="0.9" fill="currentColor" stroke="none" />' +
    '<circle cx="15.4" cy="12.8" r="0.9" fill="currentColor" stroke="none" />',

  // 15. 霞谷圆号 — coiled circular brass horn with flared bell
  horn:
    '<circle cx="10.8" cy="12.5" r="5.6" />' +
    '<circle cx="10.8" cy="12.5" r="2.6" stroke-opacity="0.55" />' +
    '<path d="M14.6 8.3c2.2-2.2 4.8-3 6.2-1.6 1.2 1.2.4 3.8-1.8 5.2-1.2.8-2.4.8-3.4.5" />' +
    '<path d="M6.4 16.2 3.5 19" />',

  // 16. 萨克斯 — J-shaped saxophone silhouette with upward flared bell
  saxophone:
    '<path d="M6.5 4.5h2.5c1.6 0 2.5 1 2.8 2.6l1.7 9.4c.3 1.8 1.5 3 3 3s2.5-1.1 2.5-2.8v-4.2" />' +
    '<path d="M16.2 11.8h5.2l-1.2 2.4h-2.8l-1.2-2.4Z" />' +
    '<path d="M9.6 9.5h2M10.2 12.2h2M10.8 14.8h2" />',

  // 17. 小提琴 — waisted violin body + scroll + diagonal bow
  violin:
    '<path d="M12 6.8V3.4a1.2 1.2 0 1 1 2.2-.7" />' +
    '<path d="M12 6.8c-2 0-3.4 1.3-3.2 3 .1.9.6 1.5 1.1 2-.9.6-1.8 1.7-1.8 3.4 0 2.5 1.7 4.3 3.9 4.3s3.9-1.8 3.9-4.3c0-1.7-.9-2.8-1.8-3.4.5-.5 1-1.1 1.1-2 .2-1.7-1.2-3-3.2-3Z" />' +
    '<path d="M5 17.5 19.5 7.5" stroke-opacity="0.72" />',

  // 18. 大提琴 — tall cello with bottom endpin + f-holes + bow
  cello:
    '<path d="M12 5.8V2.8M12 19.2v2.8" />' +
    '<path d="M12 5.8c-2.2 0-3.8 1.5-3.6 3.3.1 1 .7 1.7 1.3 2.2-1 .7-2.1 1.9-2.1 3.8 0 2.6 1.9 4.1 4.4 4.1s4.4-1.5 4.4-4.1c0-1.9-1.1-3.1-2.1-3.8.6-.5 1.2-1.2 1.3-2.2.2-1.8-1.4-3.3-3.6-3.3Z" />' +
    '<path d="M10.2 13.5v2M13.8 13.5v2M5.5 18.5 18.8 10" stroke-opacity="0.7" />',

  // 19. 欧若拉人声 — iconic Sky AURORA butterfly wings with luminous 4-point star center
  aurora:
    '<path d="M12 11.5C9.2 6.2 4.2 5.2 3.4 9c-.6 2.8 2 4.4 5.2 4-2.6 1.4-3.6 4.2-1.8 5.8 1.7 1.5 4.1-.4 5.2-3.2 1.1 2.8 3.5 4.7 5.2 3.2 1.8-1.6.8-4.4-1.8-5.8 3.2.4 5.8-1.2 5.2-4-.8-3.8-5.8-2.8-8.6 2.5Z" />' +
    '<path d="M12 7.2 13 10.5 16.2 11.5 13 12.5 12 15.8 11 12.5 7.8 11.5 11 10.5Z" fill="currentColor" stroke="none" />',

  // 20. 圣岛手碟 — UFO-domed steel handpan oval with center ding & dimple ring
  handpan:
    '<ellipse cx="12" cy="12.5" rx="9.2" ry="6" />' +
    '<ellipse cx="12" cy="11.4" rx="2.5" ry="1.4" />' +
    '<circle cx="7.2" cy="11.8" r="0.85" fill="currentColor" stroke="none" />' +
    '<circle cx="16.8" cy="11.8" r="0.85" fill="currentColor" stroke="none" />' +
    '<circle cx="9" cy="15.2" r="0.85" fill="currentColor" stroke="none" />' +
    '<circle cx="15" cy="15.2" r="0.85" fill="currentColor" stroke="none" />' +
    '<circle cx="12" cy="16" r="0.85" fill="currentColor" stroke="none" />',

  // 21. 小铃铛 — delicate handbell with top ring, clapper & chime arcs
  "small-bell":
    '<circle cx="12" cy="4.6" r="1.4" />' +
    '<path d="M7.5 14.8c0-4 1.8-7 4.5-7s4.5 3 4.5 7L18 17.2H6l1.5-2.4Z" />' +
    '<circle cx="12" cy="19.2" r="1.2" fill="currentColor" stroke="none" />' +
    '<path d="M4.2 11.5c-.6 1-.6 2.4 0 3.4M19.8 11.5c.6 1 .6 2.4 0 3.4" stroke-opacity="0.6" />',

  // 22. 祈祷大钟 — hanging temple shrine bell with top arch & flared rim
  "large-bell":
    '<path d="M4 5h16M10 5a2 2 0 0 1 4 0v2" />' +
    '<path d="M5.5 18.5c1-5.5 2.4-10.8 6.5-10.8s5.5 5.3 6.5 10.8H5.5Z" />' +
    '<path d="M7 15.2h10" stroke-opacity="0.6" />' +
    '<circle cx="12" cy="20.2" r="1.3" fill="currentColor" stroke="none" />',

  // 23. 预言大鼓 — round hand drum with V rope lacing & crossed mallets
  drum:
    '<path d="M7 4.2 17 10M17 4.2 7 10" stroke-opacity="0.72" />' +
    '<circle cx="6.8" cy="4.2" r="1.2" fill="currentColor" stroke="none" />' +
    '<circle cx="17.2" cy="4.2" r="1.2" fill="currentColor" stroke="none" />' +
    '<circle cx="12" cy="14" r="6.6" />' +
    '<path d="M6.8 14.5 9.2 17.5 12 14.2 14.8 17.5 17.2 14.5" stroke-opacity="0.72" />',

  // Mute fallback icon
  mute:
    '<path d="M11 5 6 9H3v6h3l5 4V5Z" />' +
    '<path d="m21 9-6 6M15 9l6 6" />',
});

export function renderSkyIcon(id, size = 18) {
  const body = SKY_INSTRUMENT_ICONS[id] || SKY_INSTRUMENT_ICONS.piano;
  return `<svg class="sky-icon-svg" width="${size}" height="${size}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${body}</svg>`;
}
