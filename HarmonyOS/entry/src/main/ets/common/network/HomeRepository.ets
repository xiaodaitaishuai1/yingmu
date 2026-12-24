import { http } from '@kit.NetworkKit';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { HomeSection, normalizeApi, parseHome } from './HomeCatalog';
import {
  deterministicAnimeOrder, parseAnimekoExplorePage, parseAnimekoRecommendations,
  parseAnimekoRelatedSubjects, parseAnimekoSubjectSearch, parseBangumiRelatedSubjects,
  parseBangumiSubjectSearch, RelatedContentFeed, RelatedVideoItem
} from './AnimeRelatedCatalog';
import {
  buildCatalogRelatedFeed, buildConditionFilterPayload, classifyDetailMediaKind,
  countNonSeriesCandidates, flattenHomeSections, NavigationChannelItem,
  parseCatalogCandidateList, parseChannelNavigation, parseShortDramaFallbackList,
  resolveCatalogChannelId, SeriesRelationEvaluator, withDefaultChannelMediaType
} from './RelatedCatalog';
import {
  animeTitleKey, extractPrimaryCreators, extractSeriesStem, matchSeriesRelation, relationPriority
} from './SeriesRelationPolicy';
import { CatalogDetail, CatalogEpisode, parseAnimekoDetail, parseDetail, parsePlayback } from './VideoCatalog';

interface ApiConfiguration {
  api?: string;
}

interface CachedFeedEntry {
  feed: RelatedContentFeed;
  savedAt: number;
}

interface BangumiSearchFilter {
  type: number[];
  meta_tags?: string[];
}

interface BangumiSearchBody {
  keyword: string;
  sort: string;
  filter: BangumiSearchFilter;
}

const MAX_RELATED_CACHE_ENTRIES: number = 48;
const RELATED_CACHE_TTL_MS: number = 15 * 60 * 1000;

export class HomeRepository {
  private baseUrl: string = '';
  private cachedSections: HomeSection[] = [];
  private cachedChannels: NavigationChannelItem[] = [];
  private channelsSavedAt: number = 0;
  private relatedCache: Map<string, CachedFeedEntry> = new Map<string, CachedFeedEntry>();
  private inFlightRelated: Map<string, Promise<RelatedContentFeed>> = new Map<string, Promise<RelatedContentFeed>>();

  private warnStage(stage: string, mediaKey: string, reason: string): void {
    hilog.warn(
      0x0000,
      'CatalogNetwork',
      'Stage %{public}s degraded for %{public}s: %{public}s',
      stage,
      mediaKey || '-',
      reason.slice(0, 200)
    );
  }

  private async requestHttp(
    url: string,
    method: http.RequestMethod,
    headers: Record<string, string>,
    extraData?: string
  ): Promise<string> {
    const client = http.createHttp();
    try {
      const response = await client.request(url, {
        method: method,
        header: headers,
        extraData: extraData,
        connectTimeout: 10000,
        readTimeout: 10000,
        expectDataType: http.HttpDataType.STRING
      });
      if (response.responseCode < 200 || response.responseCode >= 300) {
        hilog.warn(0x0000, 'CatalogNetwork', 'HTTP %{public}d response: %{public}s', response.responseCode, String(response.result).slice(0, 600));
        if (response.responseCode === 403 && String(response.result).includes('country_banned')) {
          throw new Error('服务暂不支持当前网络所在地区，请联系内容服务提供方');
        }
        throw new Error('HTTP ' + response.responseCode + ' ' + url);
      }
      if (typeof response.result === 'string') {
        return response.result;
      }
      return JSON.stringify(response.result);
    } finally {
      client.destroy();
    }
  }

  private baseHeaders(): Record<string, string> {
    return {
      'User-Agent': 'Aiyifan/1.0',
      'Accept': 'application/json,text/plain,*/*',
      'Accept-Language': 'zh-CN',
      'X-Region': 'cn'
    };
  }

  private animeHeaders(): Record<string, string> {
    return {
      'User-Agent': 'Aiyifan/1.0 (HarmonyOS; Anime exploration)',
      'Accept': 'application/json'
    };
  }

  private async get(url: string, customHeaders?: Record<string, string>): Promise<string> {
    return this.requestHttp(url, http.RequestMethod.GET, customHeaders || this.baseHeaders());
  }

  private async postJson(url: string, body: string, customHeaders?: Record<string, string>): Promise<string> {
    const headers = customHeaders || this.baseHeaders();
    headers['Content-Type'] = 'application/json; charset=UTF-8';
    if (!customHeaders) {
      headers['BundleId'] = 'com.cqcsy.ifvod';
      headers['Version'] = 'V3';
    }
    return this.requestHttp(url, http.RequestMethod.POST, headers, body);
  }

  private async postForm(url: string, key: string, value: string): Promise<string> {
    const headers = this.baseHeaders();
    headers['Content-Type'] = 'application/x-www-form-urlencoded; charset=UTF-8';
    const encoded = encodeURIComponent(key) + '=' + encodeURIComponent(value);
    return this.requestHttp(url, http.RequestMethod.POST, headers, encoded);
  }

  private async resolveBase(): Promise<string> {
    if (this.baseUrl) {
      return this.baseUrl;
    }
    try {
      const config: ApiConfiguration = JSON.parse(await this.get('https://dataexbbff.github.io/rawApp.json')) as ApiConfiguration;
      const configured = typeof config?.api === 'string' ? normalizeApi(config.api) : undefined;
      if (configured) {
        this.baseUrl = configured;
        return configured;
      }
    } catch (err) {
      this.warnStage('resolveBase', '', String(err));
    }
    return this.baseUrl || 'https://api.tripdata.app/';
  }

  async detail(key: string): Promise<CatalogDetail> {
    if (key.startsWith('bangumi:')) {
      const subjectId = Number(key.slice('bangumi:'.length));
      if (subjectId > 0) {
        const raw = await this.get('https://api.animeko.org/v2/subjects/' + String(subjectId), this.animeHeaders());
        return parseAnimekoDetail(raw, subjectId);
      }
    }
    const base = await this.resolveBase();
    return parseDetail(await this.get(base + 'api/Video/VideoDetails?mediaKey=' + encodeURIComponent(key)), key);
  }

  async playback(detail: CatalogDetail, episode: CatalogEpisode, forceRefresh: boolean = false): Promise<string> {
    if (!forceRefresh && /^https?:\/\//.test(episode.mediaUrl)) {
      return episode.mediaUrl;
    }
    const base = await this.resolveBase();
    const query = 'mediaKey=' + encodeURIComponent(detail.mediaKey) + '&videoId=' + episode.uniqueId +
      '&resolution=' + encodeURIComponent(episode.resolution) + '&liveLine=&subtitlePrefer=&videoType=' + detail.videoType;
    return parsePlayback(await this.get(base + 'api/Video/getPlayData?' + query), episode.resolution).mediaUrl;
  }

  async load(): Promise<HomeSection[]> {
    const base = await this.resolveBase();
    const payload = await this.get(base + 'api/List/Index');
    const sections = parseHome(payload);
    if (sections.length > 0) {
      this.cachedSections = sections;
    }
    return sections;
  }

  async relatedFeed(detail: CatalogDetail, maxRecommendations: number = 12): Promise<RelatedContentFeed> {
    const cacheKey = detail.mediaKey + ':' + String(maxRecommendations);
    const hit = this.relatedCache.get(cacheKey);
    if (hit) {
      if (Date.now() - hit.savedAt < RELATED_CACHE_TTL_MS) {
        this.relatedCache.delete(cacheKey);
        this.relatedCache.set(cacheKey, hit);
        return hit.feed;
      }
      this.relatedCache.delete(cacheKey);
    }

    const existingFlight = this.inFlightRelated.get(cacheKey);
    if (existingFlight) {
      return existingFlight;
    }

    const loadTask: Promise<RelatedContentFeed> = (
      classifyDetailMediaKind(detail) === 'anime'
        ? this.loadAnimeRelatedFeed(detail, maxRecommendations)
        : this.loadCatalogRelatedFeed(detail, maxRecommendations)
    );
    this.inFlightRelated.set(cacheKey, loadTask);
    try {
      const feed = await loadTask;
      if (feed.seriesItems.length > 0 || feed.recommendations.length > 0) {
        if (this.relatedCache.has(cacheKey)) {
          this.relatedCache.delete(cacheKey);
        } else if (this.relatedCache.size >= MAX_RELATED_CACHE_ENTRIES) {
          const oldestKey = this.relatedCache.keys().next().value as string | undefined;
          if (oldestKey) {
            this.relatedCache.delete(oldestKey);
          }
        }
        this.relatedCache.set(cacheKey, { feed: feed, savedAt: Date.now() });
      }
      return feed;
    } finally {
      this.inFlightRelated.delete(cacheKey);
    }
  }

  private async searchAnimeSubjects(keyword: string, genreTag: string, mediaKey: string): Promise<RelatedVideoItem[]> {
    let url = 'https://api.animeko.org/v2/subjects/search?q=' + encodeURIComponent(keyword) +
      '&limit=24&offset=0&sortBy=collectionDesc';
    if (genreTag) {
      url += '&tags=' + encodeURIComponent(genreTag);
    }
    try {
      const raw = await this.get(url, this.animeHeaders());
      const items = parseAnimekoSubjectSearch(raw, genreTag);
      if (items.length > 0) {
        return items;
      }
    } catch (err) {
      this.warnStage('anime.search.animeko(' + (genreTag || keyword) + ')', mediaKey, String(err));
    }

    const filter: BangumiSearchFilter = genreTag ? { type: [2], meta_tags: [genreTag] } : { type: [2] };
    const body: BangumiSearchBody = { keyword: keyword, sort: 'heat', filter: filter };
    try {
      const raw = await this.postJson('https://api.bgm.tv/v0/search/subjects', JSON.stringify(body), this.animeHeaders());
      return parseBangumiSubjectSearch(raw, genreTag);
    } catch (err) {
      this.warnStage('anime.search.bangumi(' + (genreTag || keyword) + ')', mediaKey, String(err));
      return [];
    }
  }

  private async fetchAnimeExploreFallback(mediaKey: string): Promise<RelatedVideoItem[]> {
    try {
      const homeRaw = await this.get('https://api.animeko.org/v2/home/recommendations?limit=24&offset=0', this.animeHeaders());
      const homeItems = parseAnimekoExplorePage(homeRaw);
      if (homeItems.length > 0) {
        return homeItems;
      }
    } catch (err) {
      this.warnStage('anime.exploreHome', mediaKey, String(err));
    }

    try {
      const trendRaw = await this.get('https://api.animeko.org/v2/trends/subjects?limit=24&offset=0', this.animeHeaders());
      return parseAnimekoExplorePage(trendRaw);
    } catch (err) {
      this.warnStage('anime.exploreTrends', mediaKey, String(err));
      return [];
    }
  }

  private async loadAnimeRelatedFeed(detail: CatalogDetail, maxRecommendations: number): Promise<RelatedContentFeed> {
    let subjectId = detail.mediaKey.startsWith('bangumi:') ? (Number(detail.mediaKey.slice('bangumi:'.length)) || 0) : 0;
    const excluded: Set<string> = new Set<string>([detail.mediaKey]);
    const stem = extractSeriesStem(detail.title) || detail.title.trim();
    let stemCandidates: RelatedVideoItem[] = [];
    if (subjectId <= 0 && stem) {
      stemCandidates = await this.searchAnimeSubjects(stem, '', detail.mediaKey);
      const titleKey = animeTitleKey(detail.title);
      const seasonKey = animeTitleKey(detail.title, true);
      const matches = stemCandidates.filter((it: RelatedVideoItem) => animeTitleKey(it.title, true) === seasonKey);
      const matched = matches.find((it: RelatedVideoItem) => animeTitleKey(it.title) === titleKey) || matches[0];
      matches.forEach((it: RelatedVideoItem) => excluded.add(it.mediaKey));
      if (matched && matched.mediaKey.startsWith('bangumi:')) {
        subjectId = Number(matched.mediaKey.slice('bangumi:'.length)) || 0;
      }
    }

    const headers = this.animeHeaders();
    const seriesTask: Promise<RelatedVideoItem[]> = subjectId > 0
      ? this.get('https://api.animeko.org/v2/subjects/' + String(subjectId) + '/related-subjects', headers)
        .then((raw: string) => parseAnimekoRelatedSubjects(raw, subjectId))
        .catch(async (err: Object): Promise<RelatedVideoItem[]> => {
          this.warnStage('anime.relatedSubjects.animeko', detail.mediaKey, String(err));
          try {
            const bgm = await this.get('https://api.bgm.tv/v0/subjects/' + String(subjectId) + '/subjects', headers);
            return parseBangumiRelatedSubjects(bgm, subjectId);
          } catch (bgmErr) {
            this.warnStage('anime.relatedSubjects.bangumi', detail.mediaKey, String(bgmErr));
            return [];
          }
        })
      : Promise.resolve([]);

    const recsTask: Promise<RelatedVideoItem[]> = subjectId > 0
      ? this.get(
          'https://api.animeko.org/v2/subjects/' + String(subjectId) + '/recommendations?limit=' + String(Math.max(18, maxRecommendations + 6)),
          headers
        )
        .then((raw: string) => parseAnimekoRecommendations(raw, subjectId))
        .catch((err: Object): RelatedVideoItem[] => {
          this.warnStage('anime.recommendations', detail.mediaKey, String(err));
          return [];
        })
      : Promise.resolve([]);

    const tier1 = await Promise.all([seriesTask, recsTask]);
    let rawSeries = tier1[0];
    if (rawSeries.length === 0 && stemCandidates.length > 0) {
      const currentYear = Number((detail.publishTime || '').slice(0, 4)) || 0;
      rawSeries = stemCandidates
        .filter((it: RelatedVideoItem) => !excluded.has(it.mediaKey))
        .map((it: RelatedVideoItem): RelatedVideoItem | undefined => {
          const rel = matchSeriesRelation(detail.title, currentYear, it.title, Number(it.year) || 0);
          return rel ? {
            mediaKey: it.mediaKey, title: it.title, coverUrl: it.coverUrl, updateStatus: rel,
            score: it.score, year: it.year, contentType: it.contentType, mediaType: it.mediaType, videoType: it.videoType
          } : undefined;
        })
        .filter((it: RelatedVideoItem | undefined): it is RelatedVideoItem => it !== undefined);
    }

    const seriesItems = rawSeries.filter((s: RelatedVideoItem) => Boolean(s.mediaKey) && !excluded.has(s.mediaKey)).slice(0, 16);
    seriesItems.forEach((s: RelatedVideoItem) => excluded.add(s.mediaKey));

    const recommendations: RelatedVideoItem[] = [];
    const appendUnique = (items: RelatedVideoItem[]): void => {
      for (let i = 0; i < items.length; i++) {
        if (recommendations.length >= maxRecommendations) break;
        const item = items[i];
        if (item.mediaKey && !excluded.has(item.mediaKey)) {
          excluded.add(item.mediaKey);
          recommendations.push(item);
        }
      }
    };

    appendUnique(tier1[1]);
    appendUnique(stemCandidates);

    const genres = (detail.genres || []).slice(0, 2);
    for (let i = 0; i < genres.length && recommendations.length < maxRecommendations; i++) {
      const browsed = await this.searchAnimeSubjects('', genres[i], detail.mediaKey);
      appendUnique(deterministicAnimeOrder(detail.mediaKey, browsed));
    }

    if (recommendations.length < maxRecommendations) {
      const exploreItems = await this.fetchAnimeExploreFallback(detail.mediaKey);
      appendUnique(deterministicAnimeOrder(detail.mediaKey, exploreItems));
    }

    return { seriesItems: seriesItems, recommendations: recommendations };
  }

  private evaluator(): SeriesRelationEvaluator {
    return {
      matchRelation: matchSeriesRelation,
      priorityOf: relationPriority,
      extractCreators: (director: string | undefined, actor: string | undefined): string[] =>
        extractPrimaryCreators(director, actor, 2)
    };
  }

  private async loadCatalogRelatedFeed(detail: CatalogDetail, maxRecommendations: number): Promise<RelatedContentFeed> {
    const base = await this.resolveBase();
    const stem = extractSeriesStem(detail.title);
    const creators = extractPrimaryCreators(detail.director, detail.actor, 2);

    const stemTask: Promise<RelatedVideoItem[]> = stem
      ? this.postForm(base + 'api/List/GetTitleGetData', 'SearchCriteria', stem)
        .then((raw: string) => parseCatalogCandidateList(raw))
        .catch((err: Object): RelatedVideoItem[] => {
          this.warnStage('catalog.stemSearch', detail.mediaKey, String(err));
          return [];
        })
      : Promise.resolve([]);

    const creatorTask: Promise<RelatedVideoItem[]> = creators.length > 0
      ? this.postForm(base + 'api/List/GetTitleGetData', 'SearchCriteria', creators[0])
        .then((raw: string) => parseCatalogCandidateList(raw))
        .catch((err: Object): RelatedVideoItem[] => {
          this.warnStage('catalog.creatorSearch', detail.mediaKey, String(err));
          return [];
        })
      : Promise.resolve([]);

    const tagTask: Promise<RelatedVideoItem[]> = this.fetchChannelTagCandidates(base, detail);
    const primaryGroups = await Promise.all([stemTask, creatorTask, tagTask]);
    const evalPolicy = this.evaluator();
    const nonSeriesCount = countNonSeriesCandidates(
      detail,
      primaryGroups[0],
      primaryGroups[1],
      primaryGroups[2],
      evalPolicy
    );
    const fallbackHits: RelatedVideoItem[] = nonSeriesCount < maxRecommendations
      ? await this.fetchFallbackCandidates(base, detail)
      : [];

    return buildCatalogRelatedFeed(
      detail,
      {
        stemHits: primaryGroups[0],
        creatorHits: primaryGroups[1],
        tagHits: primaryGroups[2],
        fallbackHits: fallbackHits
      },
      evalPolicy,
      maxRecommendations
    );
  }

  private async ensureChannels(base: string, mediaKey: string): Promise<NavigationChannelItem[]> {
    if (this.cachedChannels.length > 0 && Date.now() - this.channelsSavedAt < 5 * 60 * 1000) {
      return this.cachedChannels;
    }
    try {
      const raw = await this.postJson(base + 'api/Home/GetChannelNavigation', '{}');
      const parsed = parseChannelNavigation(raw);
      if (parsed.length > 0) {
        this.cachedChannels = parsed;
        this.channelsSavedAt = Date.now();
      }
      return parsed;
    } catch (err) {
      this.warnStage('catalog.ensureChannels', mediaKey, String(err));
      return this.cachedChannels;
    }
  }

  private async fetchChannelTagCandidates(base: string, detail: CatalogDetail): Promise<RelatedVideoItem[]> {
    const channels = await this.ensureChannels(base, detail.mediaKey);
    const channelId = resolveCatalogChannelId(detail);
    const channel = channels.find((c: NavigationChannelItem) => c.id === channelId);
    if (!channel) {
      return [];
    }
    try {
      const body = buildConditionFilterPayload(channel, detail.genres || [], detail.region, 24);
      const raw = await this.postJson(base + 'api/List/GetConditionFilterData', body);
      return withDefaultChannelMediaType(parseCatalogCandidateList(raw), channelId);
    } catch (err) {
      this.warnStage('catalog.channelTagFilter', detail.mediaKey, String(err));
      return [];
    }
  }

  private async fetchFallbackCandidates(base: string, detail: CatalogDetail): Promise<RelatedVideoItem[]> {
    const channelId = resolveCatalogChannelId(detail);
    if (channelId === '8') {
      try {
        const raw = await this.postJson(
          base + 'api/Home/GetRelativeVideos',
          JSON.stringify({ page: '1', size: '24', titleid: '8' })
        );
        return parseShortDramaFallbackList(raw);
      } catch (err) {
        this.warnStage('catalog.shortDramaFallback', detail.mediaKey, String(err));
        return [];
      }
    }
    if (this.cachedSections.length > 0) {
      return flattenHomeSections(this.cachedSections);
    }
    try {
      const sections = await this.load();
      return flattenHomeSections(sections);
    } catch (err) {
      this.warnStage('catalog.homeFallback', detail.mediaKey, String(err));
      return [];
    }
  }
}
