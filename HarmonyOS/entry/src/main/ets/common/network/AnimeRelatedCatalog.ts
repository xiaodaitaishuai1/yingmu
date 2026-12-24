import type { HomeVideo } from './HomeCatalog';

export interface RelatedVideoItem extends HomeVideo {
  score?: string;
  year?: string;
  contentType?: string;
  mediaType?: string;
  area?: string;
  videoType?: number;
  director?: string;
  actor?: string;
}

export interface RelatedContentFeed {
  seriesItems: RelatedVideoItem[];
  recommendations: RelatedVideoItem[];
}

interface RawAnimekoRelated {
  id?: number;
  relation?: number;
  name?: string;
  nameCn?: string;
  imageLarge?: string;
}

interface RawBangumiImages {
  large?: string;
  common?: string;
  medium?: string;
}

interface RawBangumiRelated {
  id?: number;
  type?: number;
  relation?: string;
  name?: string;
  name_cn?: string;
  images?: RawBangumiImages;
}

interface RawAnimekoRecommendation {
  subjectId?: number;
  subjectName?: string;
  subjectNameCn?: string;
  imageUrl?: string;
  desc1?: string;
  desc2?: string;
  uri?: string;
}

interface RawAnimekoSearchItem {
  id?: number;
  nsfw?: boolean;
  name?: string;
  nameCn?: string;
  airDate?: string;
  date?: string;
  imageLarge?: string;
  score?: string | number;
  mainEpisodeCount?: number;
}

interface RawAnimekoPageResponse {
  items?: RawAnimekoSearchItem[];
}

interface RawAnimekoHomeRow {
  subjectId?: number;
  subjectName?: string;
  subjectNameCn?: string;
  imageUrl?: string;
  desc1?: string;
  desc2?: string;
  uri?: string;
  subject?: RawAnimekoSearchItem;
}

interface RawAnimekoHomeResponse {
  items?: RawAnimekoHomeRow[];
}

interface RawBangumiRating {
  score?: string | number;
}

interface RawBangumiSearchItem {
  id?: number;
  type?: number;
  name?: string;
  name_cn?: string;
  date?: string;
  images?: RawBangumiImages;
  rating?: RawBangumiRating;
}

interface RawBangumiSearchResponse {
  data?: RawBangumiSearchItem[];
}

interface RankedAnimeItem {
  priority: number;
  item: RelatedVideoItem;
}

function strVal(v: string | number | undefined): string {
  if (typeof v === 'number') {
    return Number.isFinite(v) ? String(v) : '';
  }
  return typeof v === 'string' && v.trim() !== 'null' ? v.trim() : '';
}

function animeRelationWeight(label: string): number {
  if (label === '前传') return 10;
  if (label === '续集') return 9;
  if (label === '主线') return 8;
  if (label === '衍生') return 7;
  if (label === '番外') return 6;
  if (label === '总集篇') return 5;
  return 1;
}

function extractYear(raw: string): string {
  const m = raw.match(/\b(19|20)\d{2}\b/);
  return m ? m[0] : '';
}

function extractScoreText(text: string): string {
  if (!text) return '';
  const m = text.match(/(?:★\s*)?(\d{1,2}(?:\.\d+)?)\s*分|★\s*(\d{1,2}(?:\.\d+)?)/);
  if (!m) return '';
  const raw = m[1] || m[2] || '';
  const num = Number(raw);
  return num > 0 && num <= 10 ? raw : '';
}

function mixHash(seedKey: string, candidateKey: string): number {
  const combined = seedKey + '|' + candidateKey;
  let h = 2166136261;
  for (let i = 0; i < combined.length; i++) {
    h ^= combined.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return h | 0;
}

export function deterministicAnimeOrder(seedKey: string, items: RelatedVideoItem[]): RelatedVideoItem[] {
  const copy = items.slice();
  copy.sort((a: RelatedVideoItem, b: RelatedVideoItem) => mixHash(seedKey, a.mediaKey) - mixHash(seedKey, b.mediaKey));
  return copy;
}

export function upgradeAnimeCover(url: string | undefined): string {
  const clean = strVal(url);
  if (!clean.startsWith('https://')) {
    return '';
  }
  if (clean.includes('static.myani.org/subjects/') && clean.endsWith('/cover/thumb')) {
    return clean.slice(0, clean.length - '/cover/thumb'.length) + '/cover/large';
  }
  return clean;
}

function dedupeAfterSort(ranked: RankedAnimeItem[]): RelatedVideoItem[] {
  ranked.sort((a: RankedAnimeItem, b: RankedAnimeItem) => b.priority - a.priority);
  const result: RelatedVideoItem[] = [];
  const seen: Set<string> = new Set<string>();
  ranked.forEach((entry: RankedAnimeItem) => {
    if (!seen.has(entry.item.mediaKey)) {
      seen.add(entry.item.mediaKey);
      result.push(entry.item);
    }
  });
  return result;
}

export function parseAnimekoRelatedSubjects(payload: string, excludeSubjectId: number): RelatedVideoItem[] {
  const rows: RawAnimekoRelated[] = JSON.parse(payload) as RawAnimekoRelated[];
  if (!Array.isArray(rows)) return [];
  const ranked: RankedAnimeItem[] = [];
  rows.forEach((row: RawAnimekoRelated) => {
    const id = Number(row?.id) || 0;
    if (id <= 0 || id === excludeSubjectId) return;
    const title = strVal(row.nameCn) || strVal(row.name);
    if (!title) return;
    const code = Number(row.relation) || 0;
    let label = '关联';
    if (code === 2) label = '前传';
    else if (code === 3) label = '续集';
    else if (code === 1) label = '主线';
    else if (code === 11) label = '衍生';
    else if (code === 6) label = '番外';
    else if (code === 5) label = '总集篇';

    ranked.push({
      priority: animeRelationWeight(label),
      item: {
        mediaKey: 'bangumi:' + String(id),
        title: title,
        coverUrl: upgradeAnimeCover(row.imageLarge),
        updateStatus: label,
        mediaType: '番剧',
        videoType: 2
      }
    });
  });
  return dedupeAfterSort(ranked);
}

function mapBangumiRelationLabel(rawRelation: string): string {
  const rel = rawRelation.trim();
  if (rel === '前传') return '前传';
  if (rel === '续集') return '续集';
  if (rel === '主线故事') return '主线';
  if (rel === '衍生' || rel === '角色出演' || rel === '不同世界观' || rel === '相同世界观') return '衍生';
  if (rel === '番外篇') return '番外';
  if (rel === '总集篇' || rel === '全集') return '总集篇';
  return rel || '关联';
}

export function parseBangumiRelatedSubjects(payload: string, excludeSubjectId: number): RelatedVideoItem[] {
  const rows: RawBangumiRelated[] = JSON.parse(payload) as RawBangumiRelated[];
  if (!Array.isArray(rows)) return [];
  const ranked: RankedAnimeItem[] = [];
  rows.forEach((row: RawBangumiRelated) => {
    if (!row || Number(row.type) !== 2) return;
    const id = Number(row.id) || 0;
    if (id <= 0 || id === excludeSubjectId) return;
    const title = strVal(row.name_cn) || strVal(row.name);
    if (!title) return;
    const label = mapBangumiRelationLabel(strVal(row.relation));
    const cover = strVal(row.images?.large) || strVal(row.images?.common) || strVal(row.images?.medium);
    ranked.push({
      priority: animeRelationWeight(label),
      item: {
        mediaKey: 'bangumi:' + String(id),
        title: title,
        coverUrl: cover,
        updateStatus: label,
        mediaType: '番剧',
        videoType: 2
      }
    });
  });
  return dedupeAfterSort(ranked);
}

export function parseAnimekoRecommendations(payload: string, excludeSubjectId: number): RelatedVideoItem[] {
  const rows: RawAnimekoRecommendation[] = JSON.parse(payload) as RawAnimekoRecommendation[];
  if (!Array.isArray(rows)) return [];
  const result: RelatedVideoItem[] = [];
  const seen: Set<string> = new Set<string>();
  rows.forEach((row: RawAnimekoRecommendation) => {
    const id = Number(row?.subjectId) || 0;
    const uri = strVal(row?.uri);
    const desc1 = strVal(row?.desc1);
    const desc2 = strVal(row?.desc2);
    const rawImg = strVal(row?.imageUrl);
    if (id <= 0 || id === excludeSubjectId || uri || desc2 === '广告' || rawImg.includes('/ad-images/')) {
      return;
    }
    const mediaKey = 'bangumi:' + String(id);
    const title = strVal(row.subjectNameCn) || strVal(row.subjectName);
    if (!title || seen.has(mediaKey)) return;
    seen.add(mediaKey);
    const yearStr = extractYear(desc1);
    const score = extractScoreText(desc2) || extractScoreText(desc1);
    result.push({
      mediaKey: mediaKey,
      title: title,
      coverUrl: upgradeAnimeCover(rawImg),
      updateStatus: yearStr,
      score: score,
      year: yearStr,
      contentType: '番剧',
      mediaType: '番剧',
      videoType: 2
    });
  });
  return result;
}

export function parseAnimekoSubjectSearch(payload: string, genreHint: string = ''): RelatedVideoItem[] {
  const root: RawAnimekoPageResponse = JSON.parse(payload) as RawAnimekoPageResponse;
  const rows = root?.items;
  if (!Array.isArray(rows)) return [];
  const result: RelatedVideoItem[] = [];
  const seen: Set<string> = new Set<string>();
  rows.forEach((item: RawAnimekoSearchItem) => {
    if (!item || item.nsfw) return;
    const id = Number(item.id) || 0;
    const title = strVal(item.nameCn) || strVal(item.name);
    const mediaKey = 'bangumi:' + String(id);
    if (id <= 0 || !title || seen.has(mediaKey)) return;
    seen.add(mediaKey);
    const date = strVal(item.airDate) || strVal(item.date);
    const epCount = Number(item.mainEpisodeCount) || 0;
    result.push({
      mediaKey: mediaKey,
      title: title,
      coverUrl: upgradeAnimeCover(item.imageLarge),
      updateStatus: epCount > 0 ? '共 ' + String(epCount) + ' 集' : extractYear(date),
      score: strVal(item.score),
      year: extractYear(date),
      contentType: genreHint || '番剧',
      mediaType: '番剧',
      videoType: 2
    });
  });
  return result;
}

export function parseBangumiSubjectSearch(payload: string, genreHint: string = ''): RelatedVideoItem[] {
  const root: RawBangumiSearchResponse = JSON.parse(payload) as RawBangumiSearchResponse;
  const rows = root?.data;
  if (!Array.isArray(rows)) return [];
  const result: RelatedVideoItem[] = [];
  const seen: Set<string> = new Set<string>();
  rows.forEach((item: RawBangumiSearchItem) => {
    if (!item || (item.type !== undefined && Number(item.type) !== 2)) return;
    const id = Number(item.id) || 0;
    const title = strVal(item.name_cn) || strVal(item.name);
    const mediaKey = 'bangumi:' + String(id);
    if (id <= 0 || !title || seen.has(mediaKey)) return;
    seen.add(mediaKey);
    const date = strVal(item.date);
    const cover = strVal(item.images?.large) || strVal(item.images?.common) || strVal(item.images?.medium);
    result.push({
      mediaKey: mediaKey,
      title: title,
      coverUrl: cover,
      updateStatus: extractYear(date),
      score: strVal(item.rating?.score),
      year: extractYear(date),
      contentType: genreHint || '番剧',
      mediaType: '番剧',
      videoType: 2
    });
  });
  return result;
}

export function parseAnimekoExplorePage(payload: string): RelatedVideoItem[] {
  const root: RawAnimekoHomeResponse = JSON.parse(payload) as RawAnimekoHomeResponse;
  const rows = root?.items;
  if (!Array.isArray(rows)) return [];
  const result: RelatedVideoItem[] = [];
  const seen: Set<string> = new Set<string>();
  rows.forEach((row: RawAnimekoHomeRow) => {
    if (!row) return;
    if (row.subject) {
      const sub = row.subject;
      const id = Number(sub.id) || 0;
      const title = strVal(sub.nameCn) || strVal(sub.name);
      const mediaKey = 'bangumi:' + String(id);
      if (id <= 0 || !title || seen.has(mediaKey)) return;
      seen.add(mediaKey);
      const yr = extractYear(strVal(sub.airDate));
      result.push({
        mediaKey: mediaKey,
        title: title,
        coverUrl: upgradeAnimeCover(sub.imageLarge),
        updateStatus: yr,
        score: strVal(sub.score),
        year: yr,
        contentType: '番剧',
        mediaType: '番剧',
        videoType: 2
      });
      return;
    }
    const id = Number(row.subjectId) || 0;
    const uri = strVal(row.uri);
    const desc1 = strVal(row.desc1);
    const desc2 = strVal(row.desc2);
    const rawImg = strVal(row.imageUrl);
    if (id <= 0 || uri || desc2 === '广告' || rawImg.includes('/ad-images/')) return;
    const mediaKey = 'bangumi:' + String(id);
    const title = strVal(row.subjectNameCn) || strVal(row.subjectName);
    if (!title || seen.has(mediaKey)) return;
    seen.add(mediaKey);
    const yr = extractYear(desc1);
    result.push({
      mediaKey: mediaKey,
      title: title,
      coverUrl: upgradeAnimeCover(rawImg),
      updateStatus: yr,
      score: extractScoreText(desc2) || extractScoreText(desc1),
      year: yr,
      contentType: '番剧',
      mediaType: '番剧',
      videoType: 2
    });
  });
  return result;
}
