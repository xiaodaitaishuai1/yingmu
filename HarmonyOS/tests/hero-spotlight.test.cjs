const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { stripTypeScriptTypes } = require('node:module');
const path = require('node:path');
const test = require('node:test');
const { runInNewContext } = require('node:vm');

const file = path.resolve(__dirname, '../entry/src/main/ets/components/HeroSpotlight.ets');
const source = readFileSync(file, 'utf8');

function createSpotlightHarness(reduced = false, sdkApiVersion = 23) {
  let nowMs = 0;
  let nextId = 1;
  const scheduled = new Map();
  const animations = [];

  const methods = source.slice(source.indexOf('  private readonly onReduceMotionChanged'), source.indexOf('  build()'));
  const listeners = new Set();
  const sandbox = {
    deviceInfo: { sdkApiVersion },
    accessibility: {
      isAnimationReduceEnabledSync: () => reduced,
      onAnimationReduceStateChange: fn => listeners.add(fn),
      offAnimationReduceStateChange: fn => listeners.delete(fn),
    },
    HERO_AUTO_ADVANCE_MS: 5000,
    HERO_ACTIVE_DOT_WIDTH: 22,
    HERO_INACTIVE_DOT_SIZE: 6,
    Curve: { Linear: 'linear', EaseOut: 'ease-out' },
    TouchType: { Down: 0, Up: 1, Move: 2, Cancel: 3 },
    paletteFor: () => ({ accent: '#FF7A1A', surface2: '#22252E' }),
    animateTo: (opts, fn) => {
      animations.push(opts);
      fn();
    },
    setTimeout: (fn, delay) => {
      const id = nextId++;
      scheduled.set(id, { due: nowMs + delay, fn });
      return id;
    },
    clearTimeout: (id) => {
      scheduled.delete(id);
    },
  };

  const HeroClass = runInNewContext(
    stripTypeScriptTypes('(class HeroSpotlightCard {\n' + methods + '})'),
    sandbox,
    { filename: file },
  );

  const card = Object.assign(new HeroClass(), {
    reduceMotion: false,
    darkMode: true,
    sectionName: '推荐',
    items: [
      { mediaKey: 'm1', title: '沙丘 2', coverUrl: 'https://img/1', updateStatus: '新片' },
      { mediaKey: 'm2', title: '庆余年 2', coverUrl: 'https://img/2', updateStatus: '热播' },
      { mediaKey: 'm3', title: '芙莉莲', coverUrl: 'https://img/3', updateStatus: '完结' },
    ],
    activeIndex: 0,
    indicatorProgress: 0,
    lastFirstKey: 'm1',
    autoTimerId: -1,
    inViewport: true,
    isTouching: false,
  });

  function advanceBy(ms) {
    const target = nowMs + ms;
    while (true) {
      let earliestId = null;
      let earliest = null;
      for (const [id, entry] of scheduled.entries()) {
        if (entry.due <= target && (!earliest || entry.due < earliest.due)) {
          earliestId = id;
          earliest = entry;
        }
      }
      if (!earliest) break;
      nowMs = earliest.due;
      scheduled.delete(earliestId);
      earliest.fn();
    }
    nowMs = target;
  }

  return { card, animations, scheduled, advanceBy, listeners, TouchType: sandbox.TouchType };
}

test('hero spotlight removes play badge and uses 22vp active progress pill in card and skeleton', () => {
  assert.doesNotMatch(source, /Text\('▶'\)/);
  assert.doesNotMatch(source, /\.width\(34\)/);
  assert.match(source, /const HERO_ACTIVE_DOT_WIDTH: number = 22;/);
  assert.match(source, /const HERO_AUTO_ADVANCE_MS: number = 5000;/);
});

test('touching and releasing resets hero progress to 0 and recounts a full 5 seconds', () => {
  const { card, animations, scheduled, advanceBy, TouchType } = createSpotlightHarness();

  card.aboutToAppear();
  assert.equal(card.activeIndex, 0);
  assert.equal(card.indicatorProgress, 1);
  assert.equal(animations.at(-1).duration, 5000);
  assert.equal(animations.at(-1).curve, 'linear');

  // Advance 3.5s into the 5s cycle, then touch down -> must cancel and reset to 0.
  advanceBy(3500);
  assert.equal(card.activeIndex, 0);
  card.handleTouchType(TouchType.Down);
  assert.equal(card.indicatorProgress, 0);
  assert.equal(scheduled.size, 0);

  // Hold for 3s while touching -> never advances.
  advanceBy(3000);
  assert.equal(card.activeIndex, 0);

  // Release -> restarts fresh full 5000ms countdown from 0 (not remaining 1500ms).
  card.handleTouchType(TouchType.Up);
  advanceBy(4900);
  assert.equal(card.activeIndex, 0);
  advanceBy(100);
  assert.equal(card.activeIndex, 1);

  // Viewport leave/re-enter and disappear clean up timers.
  card.onViewportChanged(false);
  assert.equal(card.indicatorProgress, 0);
  assert.equal(scheduled.size, 0);
  card.onViewportChanged(true);
  assert.equal(scheduled.size, 1);
  card.aboutToDisappear();
  assert.equal(scheduled.size, 0);
});

test('reduced motion stays full, resumes with a fresh cycle and unsubscribes', () => {
  const { card, animations, scheduled, advanceBy, listeners } = createSpotlightHarness(true);
  card.aboutToAppear();
  assert.equal(listeners.size, 1);
  assert.equal(animations.length, 0);
  assert.equal(card.indicatorProgress, 1);
  assert.equal(scheduled.size, 0);
  listeners.forEach(fn => fn(false));
  advanceBy(4999);
  assert.equal(card.activeIndex, 0);
  advanceBy(1);
  assert.equal(card.activeIndex, 1);
  listeners.forEach(fn => fn(true));
  advanceBy(6000);
  assert.equal(card.activeIndex, 1);
  assert.equal(card.indicatorProgress, 1);
  assert.equal(scheduled.size, 0);
  card.aboutToDisappear();
  assert.equal(listeners.size, 0);
});

test('one item keeps its full indicator and older SDKs avoid API 23 listeners', () => {
  const { card, scheduled, listeners } = createSpotlightHarness(false, 12);
  card.aboutToAppear();
  assert.equal(listeners.size, 0);
  assert.equal(scheduled.size, 1);
  card.items = card.items.slice(0, 1);
  card.onItemsChanged();
  assert.equal(scheduled.size, 0);
  assert.equal(card.indicatorProgress, 1);
  assert.doesNotMatch(source, /if \(this.visibleItems\(\).length > 1\) \{\s*Row/);
  card.aboutToDisappear();
});
