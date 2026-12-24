export interface CatalogEpisode {
  episodeKey: string;
  uniqueId: number;
  title: string;
  mediaUrl: string;
  resolution: string;
}

export interface CatalogLanguage {
  mediaKey: string;
  name: string;
}

export interface CatalogDetail {
  mediaKey: string;
  title: string;
  description: string;
  coverUrl: string;
  videoType: number;
  episodes: CatalogEpisode[];
  typeName?: string;
  genres?: string[];
  region?: string;
  director?: string;
  actor?: string;
  publishTime?: string;
  score?: string;
  updateStatus?: string;
  languages?: CatalogLanguage[];
}

export interface PlaySource {
  mediaUrl: string;
  resolution: string;
}

interface RawEpisode {
  episodeKey?: string;
  episodeId?: number;
  episodeTitle?: string;
  mediaUrl?: string;
  resolution?: string;
}

interface RawLanguage {
  mediaKey?: string;
  name?: string;
}

interface RawDetail {
  mediaKey?: string;
  title?: string;
  introduce?: string;
  coverImgUrl?: string;
  videoType?: number;
  typeName?: string;
  cidMapper?: string;
  regional?: string;
  director?: string;
  actor?: string;
  starring?: string;
  publishTime?: string;
  score?: string;
  updateStatus?: string;
  episodes?: RawEpisode[];
}

interface DetailData {
  detailInfo?: RawDetail;
  languageList?: RawLanguage[];
}

interface DetailResponse {
  data?: DetailData;
}

interface RawSource {
  mediaUrl?: string;
  resolution?: string;
  isDefault?: boolean;
}

interface PlayData {
  list?: RawSource[];
}

interface PlayResponse {
  data?: PlayData;
}

interface RawAnimekoEpisode {
  episodeId?: string | number;
  type?: string;
  ep?: string | number;
  sort?: string | number;
  nameCn?: string;
  name?: string;
}

interface RawAnimekoTag {
  name?: string;
  count?: number;
}

interface RawAnimekoSubject {
  id?: string | number;
  type?: string;
  nameCn?: string;
  name?: string;
  summary?: string;
  imageLarge?: string;
  airDate?: string;
  score?: string | number;
  metaTags?: string[];
  tags?: RawAnimekoTag[];
  episodes?: RawAnimekoEpisode[];
}

const ORIENTATION_TAGS: Set<string> = new Set<string>(['横屏', '竖屏', '横版', '竖版']);

function value(input: string | number | undefined): string {
  if (typeof input === 'number') {
    return Number.isFinite(input) ? String(input) : '';
  }
  return typeof input === 'string' && input.trim() !== 'null' ? input.trim() : '';
}

function parseGenres(cidMapper: string | undefined): string[] {
  const raw = value(cidMapper);
  if (!raw) {
    return [];
  }
  const parts = raw.split(/[·・|/]/);
  const result: string[] = [];
  const seen: Set<string> = new Set<string>();
  for (let i = 0; i < parts.length; i++) {
    const item = parts[i].trim();
    if (item && !ORIENTATION_TAGS.has(item) && !seen.has(item)) {
      seen.add(item);
      result.push(item);
    }
  }
  return result;
}

export function parseDetail(payload: string, key: string): CatalogDetail {
  const response: DetailResponse = JSON.parse(payload) as DetailResponse;
  const raw = response?.data?.detailInfo;
  if (!raw || value(raw.mediaKey) !== key || !value(raw.title)) {
    throw new Error('视频详情无效');
  }
  const episodes: CatalogEpisode[] = [];
  const seen: Set<string> = new Set<string>();
  if (Array.isArray(raw.episodes)) {
    raw.episodes.forEach((e: RawEpisode, index: number) => {
      const epKey = e ? value(e.episodeKey) : '';
      if (!e || !epKey || seen.has(epKey)) {
        return;
      }
      seen.add(epKey);
      episodes.push({
        episodeKey: epKey,
        uniqueId: Number(e.episodeId) || 0,
        title: value(e.episodeTitle) || String(index + 1),
        mediaUrl: value(e.mediaUrl),
        resolution: value(e.resolution)
      });
    });
  }
  const languages: CatalogLanguage[] = [];
  const rawLangs = response?.data?.languageList;
  if (Array.isArray(rawLangs)) {
    rawLangs.forEach((item: RawLanguage) => {
      const langKey = item ? value(item.mediaKey) : '';
      const langName = item ? value(item.name) : '';
      if (langKey && langName) {
        languages.push({ mediaKey: langKey, name: langName });
      }
    });
  }
  return {
    mediaKey: key,
    title: value(raw.title),
    description: value(raw.introduce),
    coverUrl: value(raw.coverImgUrl),
    videoType: Number(raw.videoType) || 0,
    episodes: episodes,
    typeName: value(raw.typeName),
    genres: parseGenres(raw.cidMapper),
    region: value(raw.regional),
    director: value(raw.director),
    actor: value(raw.actor) || value(raw.starring),
    publishTime: value(raw.publishTime),
    score: value(raw.score),
    updateStatus: value(raw.updateStatus),
    languages: languages
  };
}

export function parseAnimekoDetail(payload: string, subjectId: number): CatalogDetail {
  const raw: RawAnimekoSubject = JSON.parse(payload) as RawAnimekoSubject;
  const parsedId = Number(value(raw?.id));
  if (!raw || parsedId !== subjectId || value(raw.type) !== 'ANIME') {
    throw new Error('番剧详情无效');
  }
  const title = value(raw.nameCn) || value(raw.name);
  if (!title) {
    throw new Error('番剧标题缺失');
  }
  const episodes: CatalogEpisode[] = [];
  const seen: Set<string> = new Set<string>();
  if (Array.isArray(raw.episodes)) {
    raw.episodes.forEach((ep: RawAnimekoEpisode, idx: number) => {
      if (!ep || value(ep.type) !== 'MAIN') {
        return;
      }
      const epId = Number(value(ep.episodeId));
      if (!epId || epId <= 0) {
        return;
      }
      const epKey = 'bangumi:' + String(epId);
      if (seen.has(epKey)) {
        return;
      }
      seen.add(epKey);
      const num = value(ep.ep) || value(ep.sort) || String(idx + 1);
      const epName = value(ep.nameCn) || value(ep.name);
      episodes.push({
        episodeKey: epKey,
        uniqueId: epId,
        title: epName ? num + ' · ' + epName : num,
        mediaUrl: '',
        resolution: ''
      });
    });
  }
  const genres: string[] = [];
  const seenGenres: Set<string> = new Set<string>();
  const genericTags: Set<string> = new Set<string>(['TV', 'WEB', 'OVA', 'OAD', '剧场版', '日本', '中国', '欧美', '动画', '番剧']);
  if (Array.isArray(raw.metaTags)) {
    raw.metaTags.forEach((t: string) => {
      const clean = value(t);
      if (clean && !genericTags.has(clean) && !/^\d{4}/.test(clean) && !seenGenres.has(clean)) {
        seenGenres.add(clean);
        genres.push(clean);
      }
    });
  }
  if (Array.isArray(raw.tags)) {
    raw.tags.forEach((t: RawAnimekoTag) => {
      const clean = t ? value(t.name) : '';
      if (clean && !genericTags.has(clean) && !/^\d{4}/.test(clean) && !seenGenres.has(clean) && genres.length < 6) {
        seenGenres.add(clean);
        genres.push(clean);
      }
    });
  }
  return {
    mediaKey: 'bangumi:' + String(subjectId),
    title: title,
    description: value(raw.summary),
    coverUrl: value(raw.imageLarge),
    videoType: 2,
    episodes: episodes,
    typeName: '番剧',
    genres: genres,
    publishTime: value(raw.airDate),
    score: value(raw.score),
    updateStatus: episodes.length > 0 ? '共 ' + String(episodes.length) + ' 集' : ''
  };
}

export function parsePlayback(payload: string, resolution: string): PlaySource {
  const response: PlayResponse = JSON.parse(payload) as PlayResponse;
  const list = response?.data?.list;
  const sources = Array.isArray(list)
    ? list.filter((s: RawSource) => Boolean(s && /^https?:\/\//.test(value(s.mediaUrl)) && value(s.resolution)))
    : [];
  const source = sources.find((s: RawSource) => value(s.resolution) === resolution)
    || sources.find((s: RawSource) => Boolean(s.isDefault))
    || sources[0];
  if (!source) {
    throw new Error('暂无可播放地址');
  }
  return { mediaUrl: value(source.mediaUrl), resolution: value(source.resolution) };
}
