const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { stripTypeScriptTypes } = require('node:module');
const path = require('node:path');
const test = require('node:test');
const { runInNewContext } = require('node:vm');

const homeCatalog = require('../entry/src/main/ets/common/network/HomeCatalog.ts');
const animeRelatedCatalog = require('../entry/src/main/ets/common/network/AnimeRelatedCatalog.ts');
const relatedCatalog = require('../entry/src/main/ets/common/network/RelatedCatalog.ts');
const seriesRelationPolicy = require('../entry/src/main/ets/common/network/SeriesRelationPolicy.ts');
const videoCatalog = require('../entry/src/main/ets/common/network/VideoCatalog.ts');

const repoFile = path.resolve(__dirname, '../entry/src/main/ets/common/network/HomeRepository.ets');
const repoSource = stripTypeScriptTypes(
  readFileSync(repoFile, 'utf8')
    .replace(/^import\s+[\s\S]*?from\s+['"][^'"]+['"];?\s*$/gm, '')
    .replace(/^export (?=class|interface)/gm, '')
);

function createRepoHarness(handler) {
  const warnings = [];
  const requestedUrls = [];
  const http = {
    RequestMethod: { GET: 'GET', POST: 'POST' },
    HttpDataType: { STRING: 0 },
    createHttp() {
      return {
        async request(url, options) {
          requestedUrls.push({ url, method: options.method, body: options.extraData });
          return handler(url, options);
        },
        destroy() {}
      };
    }
  };
  const hilog = {
    warn(_domain, _tag, fmt, ...args) {
      warnings.push({ fmt, args });
    }
  };
  const HomeRepository = runInNewContext(repoSource + '\nHomeRepository', {
    ...homeCatalog,
    ...animeRelatedCatalog,
    ...relatedCatalog,
    ...seriesRelationPolicy,
    ...videoCatalog,
    http,
    hilog
  }, { filename: repoFile });

  return { repo: new HomeRepository(), warnings, requestedUrls };
}

test('HomeRepository parses nested short drama fallback (type=8) and logs recoverable channel errors', async () => {
  const { repo, warnings } = createRepoHarness(async (url) => {
    if (url.includes('rawApp.json')) {
      return { responseCode: 200, result: JSON.stringify({ api: 'https://mock.tripdata.test/' }) };
    }
    if (url.endsWith('api/Home/GetChannelNavigation')) {
      throw new Error('channel nav timeout');
    }
    if (url.endsWith('api/Home/GetRelativeVideos')) {
      return {
        responseCode: 200,
        result: JSON.stringify({
          ret: 200,
          data: {
            list: [
              { type: -1, list: [{ mediaKey: 'ad-1', title: '横幅', videoType: 0 }] },
              {
                type: 8,
                list: [
                  { mediaKey: 'sd-current', title: '霸总归来', videoType: 0 },
                  { mediaKey: 'sd-101', title: '闪婚甜妻', videoType: 0, score: '8.3' },
                  { mediaKey: 'sd-102', title: '逆袭人生', videoType: 0, score: '7.9' },
                  { mediaKey: 'clip-noise', title: '短视频片段', videoType: 3 }
                ]
              }
            ]
          }
        })
      };
    }
    return { responseCode: 200, result: JSON.stringify({ ret: 200, data: [] }) };
  });

  const detail = {
    mediaKey: 'sd-current',
    title: '霸总归来',
    description: '',
    coverUrl: '',
    videoType: 0,
    typeName: '短剧',
    genres: ['甜宠'],
    episodes: [{ episodeKey: 'e1', title: '第1集', uniqueId: 1, resolution: '1080P', mediaUrl: '' }]
  };

  const feed = await repo.relatedFeed(detail, 12);
  assert.deepEqual(feed.recommendations.map((x) => x.mediaKey).sort(), ['sd-101', 'sd-102']);
  assert.ok(warnings.some((w) => String(w.args[0]).includes('catalog.ensureChannels')));
});

test('HomeRepository skips fallback network call when primary catalog recall already has >=12 non-series candidates', async () => {
  const tagItems = [];
  for (let i = 1; i <= 14; i++) {
    tagItems.push({ mediaKey: 'tv-' + i, title: '都市剧' + i, videoType: 1, contentType: '剧情' });
  }
  const { repo, requestedUrls } = createRepoHarness(async (url) => {
    if (url.includes('rawApp.json')) {
      return { responseCode: 200, result: JSON.stringify({ api: 'https://mock.tripdata.test/' }) };
    }
    if (url.endsWith('api/Home/GetChannelNavigation')) {
      return {
        responseCode: 200,
        result: JSON.stringify({
          ret: 200,
          data: { list: [{ categoryId: '4', name: '电视剧', list: [{ classifyId: '41', classifyName: '剧情', classType: 1, index: 0 }] }] }
        })
      };
    }
    if (url.endsWith('api/List/GetConditionFilterData')) {
      return { responseCode: 200, result: JSON.stringify({ ret: 200, data: { list: tagItems } }) };
    }
    if (url.endsWith('api/List/GetTitleGetData')) {
      return { responseCode: 200, result: JSON.stringify({ ret: 200, data: [] }) };
    }
    throw new Error('Unexpected fallback request: ' + url);
  });

  const feed = await repo.relatedFeed({
    mediaKey: 'tv-main',
    title: '繁花',
    description: '',
    coverUrl: '',
    videoType: 1,
    typeName: '电视剧',
    genres: ['剧情'],
    episodes: [
      { episodeKey: '1', title: '1', uniqueId: 1, resolution: '1080P', mediaUrl: '' },
      { episodeKey: '2', title: '2', uniqueId: 2, resolution: '1080P', mediaUrl: '' }
    ]
  }, 12);

  assert.equal(feed.recommendations.length, 12);
  assert.equal(feed.recommendations[0].mediaType, '电视剧');
  assert.ok(!requestedUrls.some((r) => r.url.endsWith('api/List/Index') || r.url.endsWith('api/Home/GetRelativeVideos')));
});

test('videoType 2 TV series uses catalog search instead of anime services', async () => {
  const { repo, requestedUrls } = createRepoHarness(async (url) => ({
    responseCode: 200,
    result: JSON.stringify(url.includes('rawApp.json') ? { api: 'https://mock.tripdata.test/' } : { data: [] })
  }));
  await repo.relatedFeed({
    mediaKey: 'tv_1', title: '庆余年 第二季', videoType: 2, typeName: '电视剧', episodes: [{}, {}]
  });
  assert.ok(requestedUrls.some(({ url }) => url.endsWith('api/List/GetTitleGetData')));
  assert.ok(!requestedUrls.some(({ url }) => /animeko|bgm\.tv/.test(url)));
});

test('anime subject resolution prioritizes the exact season and never guesses a different season', async () => {
  const first = { id: 100, nameCn: '虚构故事' };
  const second = { id: 200, nameCn: '虚构故事 第二季' };
  const alias = { id: 201, nameCn: '虚构故事 第2季' };
  for (const [items, expectedId] of [[[first, alias, second], 200], [[first, alias], 201], [[first], null]]) {
    const { repo, requestedUrls } = createRepoHarness(async (url) => ({
      responseCode: 200,
      result: JSON.stringify(url.includes('/subjects/search') ? { items } : [])
    }));
    const feed = await repo.relatedFeed({
      mediaKey: 'catalog-anime', title: '虚构故事第二季', videoType: 2, typeName: '动漫', episodes: []
    });
    const requests = requestedUrls.map(({ url }) => url).filter(url => /\/subjects\/\d+\//.test(url));
    assert.equal(requests.length, expectedId ? 2 : 0);
    assert.ok(requests.every(url => url.includes('/subjects/' + expectedId + '/')));
    assert.ok(![...feed.seriesItems, ...feed.recommendations].some(item =>
      item.mediaKey === 'bangumi:200' || item.mediaKey === 'bangumi:201'
    ));
    assert.ok(feed.seriesItems.some(item => item.mediaKey === 'bangumi:100'));
  }
});

test('HomeRepository fills anime recommendations up to 12 via 3-tier fallback (recommendations -> genre -> explore)', async () => {
  const { repo } = createRepoHarness(async (url) => {
    if (url.includes('/related-subjects')) {
      return {
        responseCode: 200,
        result: JSON.stringify([{ id: 501, relation: 3, name: 'S2', nameCn: '芙莉莲 第二季', imageLarge: 'https://static.myani.org/subjects/501/cover/thumb' }])
      };
    }
    if (url.includes('/subjects/400602/recommendations')) {
      return {
        responseCode: 200,
        result: JSON.stringify([
          { subjectId: 601, subjectNameCn: '迷宫饭', imageUrl: 'https://static.myani.org/subjects/601/cover/thumb', desc1: '2024', desc2: '8.5 分' },
          { subjectId: 602, subjectNameCn: '药屋少女的呢喃', imageUrl: 'https://static.myani.org/subjects/602/cover/thumb', desc1: '2023', desc2: '8.4 分' }
        ])
      };
    }
    if (url.includes('/v2/subjects/search') && url.includes('tags=')) {
      const items = [];
      for (let i = 1; i <= 6; i++) {
        items.push({ id: 700 + i, nameCn: '奇幻番' + i, airDate: '2023-10-01', score: 7.8, imageLarge: 'https://static.myani.org/subjects/' + (700 + i) + '/cover/thumb' });
      }
      return { responseCode: 200, result: JSON.stringify({ items }) };
    }
    if (url.includes('/v2/home/recommendations')) {
      const items = [];
      for (let i = 1; i <= 8; i++) {
        items.push({ subjectId: 800 + i, subjectNameCn: '探索番' + i, imageUrl: 'https://static.myani.org/subjects/' + (800 + i) + '/cover/thumb', desc1: '2022', desc2: '8.0 分' });
      }
      return { responseCode: 200, result: JSON.stringify({ items }) };
    }
    return { responseCode: 200, result: JSON.stringify({ items: [] }) };
  });

  const feed = await repo.relatedFeed({
    mediaKey: 'bangumi:400602',
    title: '葬送的芙莉莲',
    description: '',
    coverUrl: '',
    videoType: 2,
    genres: ['奇幻'],
    episodes: []
  }, 12);

  assert.deepEqual(feed.seriesItems.map((x) => x.mediaKey), ['bangumi:501']);
  assert.equal(feed.recommendations.length, 12);
  assert.equal(feed.recommendations[0].mediaKey, 'bangumi:601');
  assert.equal(feed.recommendations[1].mediaKey, 'bangumi:602');
  assert.ok(!feed.recommendations.some((x) => x.mediaKey === 'bangumi:501' || x.mediaKey === 'bangumi:400602'));
});

test('HomeRepository coalesces concurrent requests, avoids caching empty failures and uses true LRU eviction', async () => {
  let failMode = true;
  let recHits = 0;
  const { repo, warnings } = createRepoHarness(async (url) => {
    if (url.includes('/related-subjects')) {
      if (failMode) throw new Error('network down');
      return { responseCode: 200, result: '[]' };
    }
    if (url.includes('/subjects/') && url.includes('/recommendations')) {
      recHits++;
      await new Promise((r) => setTimeout(r, 15));
      if (failMode) throw new Error('network down');
      const m = url.match(/\/subjects\/(\d+)\//);
      const id = Number(m[1]);
      return {
        responseCode: 200,
        result: JSON.stringify([{ subjectId: id + 10000, subjectNameCn: '推荐-' + id, imageUrl: 'https://static.myani.org/subjects/1/cover/thumb', desc1: '2024', desc2: '8.0 分' }])
      };
    }
    if (failMode) throw new Error('network down');
    return { responseCode: 200, result: JSON.stringify({ items: [] }) };
  });

  const makeDetail = (id) => ({
    mediaKey: 'bangumi:' + id,
    title: '番剧' + id,
    description: '',
    coverUrl: '',
    videoType: 2,
    genres: [],
    episodes: []
  });

  // 1. 失败时记录 hilog.warn 且空结果不缓存
  const emptyFeed = await repo.relatedFeed(makeDetail(1), 1);
  assert.equal(emptyFeed.recommendations.length, 0);
  assert.ok(warnings.length > 0);

  // 2. 恢复后重新请求可成功，且并发两次同 key 合并为 1 次请求
  failMode = false;
  recHits = 0;
  const [r1, r2] = await Promise.all([
    repo.relatedFeed(makeDetail(1), 1),
    repo.relatedFeed(makeDetail(1), 1)
  ]);
  assert.equal(recHits, 1);
  assert.equal(r1.recommendations.length, 1);
  assert.equal(r2.recommendations.length, 1);

  // 3. 填满 48 条缓存后访问 id=1 刷新其 LRU 顺序，插入 id=49 应淘汰 id=2 而保留 id=1
  for (let id = 2; id <= 48; id++) {
    await repo.relatedFeed(makeDetail(id), 1);
  }
  const hitsBeforeLruTouch = recHits;
  await repo.relatedFeed(makeDetail(1), 1); // 命中缓存并刷新 LRU
  assert.equal(recHits, hitsBeforeLruTouch);

  await repo.relatedFeed(makeDetail(49), 1); // 淘汰最久未访问的 id=2
  const hitsAfter49 = recHits;

  await repo.relatedFeed(makeDetail(1), 1); // id=1 仍在缓存中，不触发网络请求
  assert.equal(recHits, hitsAfter49);

  await repo.relatedFeed(makeDetail(2), 1); // id=2 已被淘汰，重新触发网络请求
  assert.equal(recHits, hitsAfter49 + 1);
});
