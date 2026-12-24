const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {
  LIGHT_PALETTE,
  DARK_PALETTE,
  RADIUS,
  SPACE,
  paletteFor,
  formatTime,
  progressRatio,
  isAnimeVideo
} = require('../entry/src/main/ets/common/theme/CapsuleTheme.ts');

assert.equal(LIGHT_PALETTE.pageBg, '#F3F2F0');
assert.equal(LIGHT_PALETTE.surface, '#FFFFFF');
assert.equal(LIGHT_PALETTE.surface2, '#E7E5E2');
assert.equal(LIGHT_PALETTE.textPrimary, '#18181B');
assert.equal(LIGHT_PALETTE.textSecondary, '#6B7280');
assert.equal(LIGHT_PALETTE.accent, '#FF7A1A');
assert.equal(LIGHT_PALETTE.accentText, '#D45800');
assert.equal(LIGHT_PALETTE.accentSoft, '#1FFF7A1A');

assert.equal(DARK_PALETTE.pageBg, '#0C0D10');
assert.equal(DARK_PALETTE.surface, '#16181E');
assert.equal(DARK_PALETTE.surface2, '#22252E');
assert.equal(DARK_PALETTE.textPrimary, '#F4F5F7');
assert.equal(DARK_PALETTE.textSecondary, '#9CA3AF');
assert.equal(DARK_PALETTE.accent, '#FF7A1A');
assert.equal(DARK_PALETTE.accentText, '#FF9447');
assert.equal(DARK_PALETTE.accentSoft, '#29FF7A1A');

assert.deepEqual(RADIUS, { sm: 10, md: 14, lg: 18, xl: 22, sheet: 24, pill: 999 });
assert.equal(SPACE.pageX, 16);
assert.equal(paletteFor(false), LIGHT_PALETTE);
assert.equal(paletteFor(true), DARK_PALETTE);

assert.equal(formatTime(0), '00:00');
assert.equal(formatTime(65), '01:05');
assert.equal(formatTime(3661), '1:01:01');
assert.equal(progressRatio(50, 200), 0.25);
assert.equal(progressRatio(300, 200), 1);
assert.equal(progressRatio(-1, 200), 0);
assert.equal(isAnimeVideo(4), true);
assert.equal(isAnimeVideo(1, '热播新番'), true);
assert.equal(isAnimeVideo(1, '动作电影'), false);

const baseColors = JSON.parse(fs.readFileSync(path.join(__dirname, '../entry/src/main/resources/base/element/color.json'), 'utf8')).color;
const darkColors = JSON.parse(fs.readFileSync(path.join(__dirname, '../entry/src/main/resources/dark/element/color.json'), 'utf8')).color;
const toMap = (items) => Object.fromEntries(items.map((item) => [item.name, item.value]));
const lightMap = toMap(baseColors);
const darkMap = toMap(darkColors);

assert.equal(lightMap.page_bg, '#F3F2F0');
assert.equal(lightMap.accent, '#FF7A1A');
assert.equal(lightMap.accent_text, '#D45800');
assert.equal(darkMap.page_bg, '#0C0D10');
assert.equal(darkMap.surface, '#16181E');
assert.equal(darkMap.accent_text, '#FF9447');

console.log('PASS: Dynamic Capsule theme tokens, color resources and helpers');
