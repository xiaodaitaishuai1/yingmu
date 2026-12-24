const assert = require('node:assert/strict');
const test = require('node:test');
const { parseDetail, parseAnimekoDetail } = require('../entry/src/main/ets/common/network/VideoCatalog.ts');
const {
  extractSeriesStem,
  matchSeriesRelation,
  relationPriority,
  extractPrimaryCreators,
  RelatedNavigationHistory
} = require('../entry/src/main/ets/common/network/SeriesRelationPolicy.ts');
const {
  parseAnimekoRelatedSubjects,
  parseBangumiRelatedSubjects,
  parseAnimekoRecommendations
} = require('../entry/src/main/ets/common/network/AnimeRelatedCatalog.ts');
const {
  buildCatalogRelatedFeed,
  classifyCandidateKind,
  classifyDetailMediaKind,
  parseShortDramaFallbackList,
  resolveCatalogChannelId
} = require('../entry/src/main/ets/common/network/RelatedCatalog.ts');
const { VideoPageSession } = require('../entry/src/main/ets/pages/VideoPageSession.ts');

test('series stem extraction and false-positive guards', () => {
  assert.equal(extractSeriesStem('庆余年第二季'), '庆余年');
  assert.equal(matchSeriesRelation('庆余年第二季', 2024, '庆余年', 2019), '前作');
  assert.equal(matchSeriesRelation('唐人街探案2', 2018, '唐人街探案3 (国语版)', 2021), '续集');
  assert.equal(matchSeriesRelation('爱情公寓', 2009, '爱情而已', 2023), '');
  assert.equal(matchSeriesRelation('天空之城', 1986, '天空之眼', 2015), '');
});

test('animeko and bangumi related normalization, priority deduplication and ad filtering', () => {
  const animeRelated = parseAnimekoRelatedSubjects(JSON.stringify([
    { id: 515759, relation: 99, name: 's2-other', nameCn: '葬送的芙莉莲 第二季', imageLarge: 'https://static.myani.org/subjects/515759/cover/thumb' },
    { id: 459283, relation: 11, name: 'spinoff', nameCn: '芙莉莲 小剧场', imageLarge: 'https://static.myani.org/subjects/459283/cover/thumb' },
    { id: 515759, relation: 3, name: 's2', nameCn: '葬送的芙莉莲 第二季', imageLarge: 'https://static.myani.org/subjects/515759/cover/thumb' },
    { id: 399999, relation: 2, name: 's0', nameCn: '芙莉莲 前传', imageLarge: 'https://static.myani.org/subjects/399999/cover/thumb' }
  ]), 400602);
  assert.deepEqual(animeRelated.map((x) => x.updateStatus), ['前传', '续集', '衍生']);
  assert.ok(animeRelated[0].coverUrl.endsWith('/cover/large'));

  const recPayload = [
    { subjectId: -390592, subjectName: '', subjectNameCn: '91短剧', imageUrl: 'https://static.myani.org/ad-images/1.jpg', desc1: '推广', desc2: '广告', uri: 'https://ad.example' }
  ];
  for (let i = 1; i <= 10; i++) {
    recPayload.push({
      subjectId: 600000 + i,
      subjectName: 'Anime' + i,
      subjectNameCn: '推荐番剧' + i,
      imageUrl: 'https://static.myani.org/subjects/' + (600000 + i) + '/cover/thumb',
      desc1: '2024 年 10 月',
      desc2: '3 万收藏 · 8.4 分'
    });
  }
  const animeRecs = parseAnimekoRecommendations(JSON.stringify(recPayload), 400602);
  assert.equal(animeRecs.length, 10);
  assert.equal(animeRecs[0].score, '8.4');
  assert.ok(!animeRecs.some((x) => x.title.includes('91短剧')));

  const bgmRelated = parseBangumiRelatedSubjects(JSON.stringify([
    { id: 11, type: 1, relation: '书籍', name: '漫画', name_cn: '原作漫画' },
    { id: 12, type: 2, relation: '不同世界观', name: 'Alt', name_cn: '平行篇', images: { large: 'https://lain.bgm.tv/alt.jpg' } },
    { id: 13, type: 2, relation: '角色出演', name: 'Cameo', name_cn: '客串篇', images: { large: 'https://lain.bgm.tv/cameo.jpg' } },
    { id: 14, type: 2, relation: '全集', name: 'Recap', name_cn: '总集剧场', images: { large: 'https://lain.bgm.tv/recap.jpg' } },
    { id: 15, type: 2, relation: '续集', name: 'S2', name_cn: '第二季', images: { large: 'https://lain.bgm.tv/s2.jpg' } }
  ]), 10);
  assert.deepEqual(bgmRelated.map((x) => x.mediaKey), ['bangumi:15', 'bangumi:12', 'bangumi:13', 'bangumi:14']);
  assert.deepEqual(bgmRelated.map((x) => x.updateStatus), ['续集', '衍生', '衍生', '总集篇']);
});

test('short drama nested fallback parser and media kind classification without bare videoType=0 movie assumption', () => {
  const nestedShortPayload = JSON.stringify({
    ret: 200,
    data: {
      list: [
        {
          type: -1,
          list: [{ mediaKey: 'banner-1', title: '广告横幅', videoType: 0 }]
        },
        {
          type: 8,
          pageCount: 3,
          list: [
            { mediaKey: 'sd-1', title: '闪婚总裁契约妻', videoType: 0, score: '8.1' },
            { mediaKey: 'short-clip', title: '小视频片段', videoType: 3 },
            { mediaKey: 'sd-2', title: '龙王归来', videoType: 1 }
          ]
        }
      ]
    }
  });
  const parsedShorts = parseShortDramaFallbackList(nestedShortPayload);
  assert.deepEqual(parsedShorts.map((x) => x.mediaKey), ['sd-1', 'sd-2']);
  assert.equal(parsedShorts[0].mediaType, '短剧');

  // 无 mediaType 的 videoType=0 候选不会被误判为 movie
  assert.equal(classifyCandidateKind({ mediaKey: 'raw-0', title: '无标签短剧', coverUrl: '', updateStatus: '', videoType: 0 }), 'unknown');
  // videoType=1 的真实电影正确识别为 movie，且归入电影频道 '3'
  assert.equal(classifyCandidateKind({ mediaKey: 'film-1', title: '流浪地球', coverUrl: '', updateStatus: 'HD', mediaType: '电影', videoType: 1 }), 'movie');
  const movieDetailV1 = {
    mediaKey: 'film-1',
    title: '流浪地球',
    description: '',
    coverUrl: '',
    videoType: 1,
    typeName: '电影',
    episodes: [{ episodeKey: 'e1', title: '国语', uniqueId: 1, resolution: '1080P', mediaUrl: '' }, { episodeKey: 'e2', title: '原声', uniqueId: 2, resolution: '1080P', mediaUrl: '' }]
  };
  assert.equal(classifyDetailMediaKind(movieDetailV1), 'movie');
  assert.equal(resolveCatalogChannelId(movieDetailV1), '3');
});

test('videoType 2 respects explicit catalog labels and episode evidence', () => {
  const tv = { mediaKey: 'tv_1', title: '庆余年 第二季', videoType: 2, typeName: '电视剧', episodes: [{}, {}] };
  assert.equal(classifyDetailMediaKind(tv), 'tv');
  assert.equal(resolveCatalogChannelId(tv), '4');
  assert.equal(classifyDetailMediaKind({ ...tv, typeName: '电影' }), 'movie');
  assert.equal(classifyDetailMediaKind({ ...tv, typeName: '短剧' }), 'short');
  assert.equal(classifyDetailMediaKind({ ...tv, typeName: '动漫' }), 'anime');
  assert.equal(classifyDetailMediaKind({ ...tv, mediaKey: 'bangumi:123' }), 'anime');
  const candidate = { mediaKey: 'tv_1', videoType: 2 };
  assert.equal(classifyCandidateKind({ ...candidate, mediaType: '电视剧' }), 'tv');
  assert.equal(classifyCandidateKind({ ...candidate, contentType: '电视剧' }), 'tv');
  assert.equal(classifyCandidateKind({ ...candidate, updateStatus: '共 36 集' }), 'tv');
  assert.equal(classifyCandidateKind({ ...candidate, mediaType: '番剧' }), 'anime');
  assert.equal(classifyCandidateKind({ ...candidate, mediaType: '动画' }), 'anime');
  assert.equal(classifyCandidateKind(candidate), 'unknown');
});

test('retry keeps the latest requested video after switching and popping history', () => {
  const session = new VideoPageSession();
  const history = new RelatedNavigationHistory();
  session.beginDetailLoad('A');
  history.pushBeforeNavigating('A', 'B');
  session.beginDetailLoad('B');
  history.pushBeforeNavigating('B', 'C');
  const failed = session.beginDetailLoad('C');
  const retry = session.beginDetailLoad();
  assert.equal(retry.mediaKey, 'C');
  assert.equal(session.isCurrentDetail(failed.detailSeq), false);
  assert.deepEqual(history.snapshot(), ['A', 'B']);
  session.beginDetailLoad(history.popPrevious());
  assert.equal(session.beginDetailLoad().mediaKey, 'B');
  assert.deepEqual(history.snapshot(), ['A']);
  session.deactivate();
  session.activate();
  assert.equal(session.beginDetailLoad().mediaKey, '');
});

test('catalog dual-section split, language deduplication and 12-item reranking', () => {
  const detail = parseDetail(JSON.stringify({
    data: {
      detailInfo: {
        mediaKey: 'det2',
        title: '唐人街探案2',
        introduce: '简介',
        coverImgUrl: 'https://img/2.jpg',
        videoType: 0,
        typeName: '电影',
        cidMapper: '悬疑·喜剧·横屏',
        regional: '大陆',
        director: '陈思诚',
        publishTime: '2018-02-16',
        episodes: [{ episodeKey: 'e1', episodeId: 1, episodeTitle: '正片' }]
      },
      languageList: [
        { mediaKey: 'det2', name: '国语' },
        { mediaKey: 'det2-yue', name: '粤语' }
      ]
    }
  }), 'det2');
  assert.deepEqual(detail.genres, ['悬疑', '喜剧']);

  const tagHits = [];
  for (let i = 1; i <= 14; i++) {
    tagHits.push({
      mediaKey: 'mys-' + i,
      title: '悬疑片' + i,
      coverUrl: '',
      updateStatus: '',
      contentType: '悬疑',
      mediaType: '电影',
      area: '大陆',
      videoType: 0,
      score: '7.5',
      year: '2022'
    });
  }
  const feed = buildCatalogRelatedFeed(detail, {
    stemHits: [
      { mediaKey: 'det1', title: '唐人街探案', coverUrl: '', updateStatus: '', mediaType: '电影', year: '2015', videoType: 0 },
      { mediaKey: 'det2-yue', title: '唐人街探案2 (粤语)', coverUrl: '', updateStatus: '', mediaType: '电影', year: '2018', videoType: 0 },
      { mediaKey: 'det3', title: '唐人街探案3', coverUrl: '', updateStatus: '', mediaType: '电影', year: '2021', videoType: 0 }
    ],
    creatorHits: [
      { mediaKey: 'creator1', title: '误杀', coverUrl: '', updateStatus: '', contentType: '悬疑', mediaType: '电影', area: '大陆', director: '陈思诚', score: '8.6', videoType: 0 }
    ],
    tagHits: tagHits,
    fallbackHits: []
  }, {
    matchRelation: matchSeriesRelation,
    priorityOf: relationPriority,
    extractCreators: (d, a) => extractPrimaryCreators(d, a, 2)
  }, 12);

  assert.deepEqual(feed.seriesItems.map((x) => x.mediaKey), ['det1', 'det3']);
  assert.equal(feed.recommendations.length, 12);
  assert.equal(feed.recommendations[0].mediaKey, 'creator1');
  assert.ok(!feed.recommendations.some((x) => ['det1', 'det2', 'det2-yue', 'det3'].includes(x.mediaKey)));
});

test('animeko detail parser, cycle-free back stack and VideoPageSession concurrency guards', () => {
  const animeDetail = parseAnimekoDetail(JSON.stringify({
    id: 400602,
    type: 'ANIME',
    nameCn: '葬送的芙莉莲',
    summary: '冒险故事',
    imageLarge: 'https://static.myani.org/subjects/400602/cover/large',
    score: '8.6',
    metaTags: ['TV', '奇幻', '冒险'],
    episodes: [{ episodeId: 9001, type: 'MAIN', ep: '1', nameCn: '冒险的结束' }]
  }), 400602);
  assert.equal(animeDetail.mediaKey, 'bangumi:400602');
  assert.equal(animeDetail.episodes.length, 1);

  const navHistory = new RelatedNavigationHistory(4);
  navHistory.pushBeforeNavigating('v1', 'v2');
  navHistory.pushBeforeNavigating('v2', 'v3');
  navHistory.pushBeforeNavigating('v3', 'v2');
  assert.deepEqual(navHistory.snapshot(), ['v1']);
  assert.equal(navHistory.popPrevious(), 'v1');
  assert.equal(navHistory.canPop(), false);

  const session = new VideoPageSession();
  const loadA = session.beginDetailLoad('video-a');
  const epA1 = session.beginEpisodeLoad();
  // 选集切换只递增 episodeSeq，不会破坏当前详情代次（确保 loading 必然归零）
  assert.equal(session.isCurrentDetail(loadA.detailSeq), true);
  assert.equal(session.isCurrentEpisode(epA1), true);
  assert.equal(session.isCurrentRelated(loadA.relatedSeq, 'video-a', 'video-a'), true);

  const epA2 = session.beginEpisodeLoad();
  assert.equal(session.isCurrentEpisode(epA1), false);
  assert.equal(session.isCurrentEpisode(epA2), true);
  assert.equal(session.isCurrentDetail(loadA.detailSeq), true);

  // 页内切换到 video-b：立即使 video-a 的详情、选集、相关推荐令牌全部失效
  const loadB = session.beginDetailLoad('video-b');
  assert.equal(session.isCurrentDetail(loadA.detailSeq), false);
  assert.equal(session.isCurrentEpisode(epA2), false);
  assert.equal(session.isCurrentRelated(loadA.relatedSeq, 'video-a', 'video-a'), false);
  assert.equal(session.isCurrentRelated(loadB.relatedSeq, '', 'video-b'), false);
  assert.equal(session.isCurrentRelated(loadB.relatedSeq, 'video-b', 'video-b'), true);

  session.deactivate();
  assert.equal(session.isCurrentDetail(loadB.detailSeq), false);
  assert.equal(session.isCurrentRelated(loadB.relatedSeq, 'video-b', 'video-b'), false);
});
