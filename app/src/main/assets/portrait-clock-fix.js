/* YakBrowser portrait fix: optionally move the site's clock group — the
   clock pill and the two round icons next to it, anchored in the
   bottom-right corner — into a TOP corner of the screen, left or right
   per the "Move clock" side setting.
   Portrait screens only (@media (orientation: portrait)), so landscape
   never sees the override, and only while the app has set the opt-in
   attributes on <html> ("Move clock" setting, default OFF; side
   data-yak-clock-side = left|right, default left). The style element is
   installed once per document; the app toggles the attributes live, so
   flipping the setting or the side moves the group immediately without
   reloading the game.

   Structure (bundle-stable): GROUP = div.absolute.bottom-3.right-3
   .flex.items-center, whose children are [INNER = div.flex.items-center
   holding the pill + the two icon imgs] and [the site's gear BUTTON].
   The selector pins GROUP by its Tailwind anchoring classes; !important
   beats the loaded site stylesheet and any inline resize styles.

   PORTRAIT ZOOM: the app applies `zoom: 0.78 !important` in document-start
   CSS, not in a delayed layout poll. The moved clock uses the same factor
   from its very first render. Every length below is in the group's
   LOCAL units = screen px / 0.78, and renders at exactly the screen
   target (validated live over CDP on the reference device). If the
   site ever changes the factor or the reference viewport, rescale.

   Placement (screen targets, local values in parentheses):
   - GROUP position:fixed at top 14 (17.95) — the top row, level with
       the location title (panel y=14..63) — and left 4 (5.13) when
       data-yak-clock-side="left", right 4 (5.13) when "right". The
       side attribute is missing-safe: without it the base rule keeps
       the old left placement. Left mode nests the cluster in the
       top-left corner while orientation-override.js section 4e slides
       the title cluster right (right: 36px) to make room; right mode
       owns the top-right corner while 4e slides the title cluster
       left (left: 36px) — in both modes 4e drops the resource stack
       to y=72, clear of this row (bottom y=42). Measured clean on
       device: left row x=4..113 (home button follows at x=119),
       right row x=272..380 (inbox button ends x=265).
   - INNER transform:scale(1.2): the natural row is ~23px tall on
       screen (30 local); 23.4 * 1.2 = 28 on screen, level with the
       home and inbox buttons (27) so the whole top row reads as one
       line. transform-origin follows the anchored corner — top left in
       left mode, top right in right mode — so the scaled row grows
       INWARD from its edge and never past the screen edge (scaling
       from top left in right mode would push the rain icon 14px off
       screen: inner is 90.3 local wide, 1.2x = 108.4, measured live).
       The scale must NOT sit on GROUP: a transformed element becomes
       the containing block for fixed descendants, which drags the gear
       into the clock box.
   - The site's gear BUTTON stays bottom-right: fixed to the same
       viewport box the site's own fixed chrome anchors to, sized to
       the chat bubble's footprint — 49x48 box with a 25x24 glyph at 12px
       padding (62.82 / 61.54 / 32.05 / 30.77 / 15.38 local) — centered
       under the chat bubble (same x column: right 4 => x331 = chat x)
       and at its original height from the screen edge (bottom 8 =>
       glyph bottom 812).
   (The app's native floating gear lives at the window's top-left; if
   "Settings access" ever shows it again it overlaps this row — that
   toggle is off on the reference device.) */
(function () {
  'use strict';

  if (window.__yakClockFix) {
    return;
  }
  window.__yakClockFix = true;

  var GROUP = 'div.absolute.bottom-3.right-3.flex.items-center';
  var style = document.createElement('style');
  style.textContent =
    '@media (orientation: portrait) {' +
    '  html[data-yak-clock-tl] ' + GROUP + ' {' +
    '    zoom: 0.78 !important;' +
    '    position: fixed !important;' +
    '    top: 17.95px !important;' +
    '    left: 5.13px !important;' +
    '    right: auto !important;' +
    '    bottom: auto !important;' +
    '  }' +
    '  html[data-yak-clock-tl][data-yak-clock-side="right"] ' + GROUP + ' {' +
    '    left: auto !important;' +
    '    right: 5.13px !important;' +
    '  }' +
    '  html[data-yak-clock-tl] ' + GROUP + ' > div.flex.items-center {' +
    '    transform: scale(1.2) !important;' +
    '    transform-origin: top left !important;' +
    '  }' +
    '  html[data-yak-clock-tl][data-yak-clock-side="right"] ' + GROUP + ' > div.flex.items-center {' +
    '    transform-origin: top right !important;' +
    '  }' +
    '  html[data-yak-clock-tl] ' + GROUP + ' > button {' +
    '    position: fixed !important;' +
    '    margin: 0 !important;' +
    '    width: 62.82px !important;' +
    '    height: 61.54px !important;' +
    '    padding: 15.38px !important;' +
    '    right: 5.13px !important;' +
    '    bottom: 10.26px !important;' +
    '  }' +
    '  html[data-yak-clock-tl] ' + GROUP + ' > button > img {' +
    '    width: 32.05px !important;' +
    '    height: 30.77px !important;' +
    '  }' +
    '}';
  (document.head || document.documentElement).appendChild(style);
})();
