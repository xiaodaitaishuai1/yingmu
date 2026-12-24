const GENERIC_STEMS: Set<string> = new Set<string>([
  '电影', '电视剧', '短剧', '微短剧', '动漫', '动画', '番剧', '综艺', '纪录片',
  '剧场版', '特别篇', '番外篇', '总集篇', '大结局', '全集', '正片', '预告', '未命名'
]);

const INVALID_CREATORS: Set<string> = new Set<string>([
  '未知', '暂无', '佚名', '群演', '不详', '内详', '无', 'null', 'n/a'
]);

export function cleanSeriesTitle(raw: string): string {
  let current = raw.normalize('NFKC').trim();
  current = current.replace(
    /\s*(?:[(（[【](?:国语|粤语|英语|日语|韩语|中字|双语|原声|配音|普通话|台配|4K|1080P|HD|BD|超清|高清|蓝光|完结|全集|未删减|导演剪辑|加长|修复|重制)[^)）\]】]*[)）\]】])+\s*$/i,
    ''
  ).trim();
  current = current.replace(
    /[\s·:：-]*(?:国语版|粤语版|英语版|原声版|配音版|普通话版|未删减版|超清版|高清版|4K版)\s*$/i,
    ''
  ).trim();
  return current;
}

function countCjk(text: string): number {
  const matches = text.match(/[\u4e00-\u9fa5]/g);
  return matches ? matches.length : 0;
}

function isValidStem(stem: string): boolean {
  if (!stem || GENERIC_STEMS.has(stem) || /^\d+$/.test(stem)) {
    return false;
  }
  const cjk = countCjk(stem);
  if (cjk >= 2) {
    return stem.length <= 14;
  }
  const alnum = stem.replace(/[^A-Za-z0-9]/g, '');
  return alnum.length >= 4 && stem.length <= 28;
}

export function extractSeriesStem(rawTitle: string): string {
  const cleaned = cleanSeriesTitle(rawTitle);
  if (!cleaned) {
    return '';
  }
  let candidate = cleaned
    .replace(/[\s·:：-]*(?:第\s*[一二三四五六七八九十百零两0-9]+\s*[季部章篇辑期]|Season\s*\d+|Part\s*\d+|S\d{1,2})\s*$/i, '')
    .replace(/[\s·:：-]*(?:前传|外传|后传|番外篇?|特别篇|总集篇|剧场版|大电影|电影版).*$/, '')
    .replace(/[\s·:：-]*(?:[ⅠⅡⅢⅣⅤⅥⅦⅧⅨⅩ]|\s(?:II|III|IV|V|VI))\s*$/, '')
    .trim();

  const numMatch = candidate.match(/^(.{2,}?[\u4e00-\u9fa5A-Za-z])\s*([1-9]|1[0-9]|20)$/);
  if (numMatch && numMatch[1]) {
    candidate = numMatch[1].trim();
  }
  const colonMatch = candidate.match(/^(.{2,}?)\s*[：:]\s*.+$/);
  if (colonMatch && colonMatch[1] && isValidStem(colonMatch[1].trim())) {
    candidate = colonMatch[1].trim();
  }
  const zhiMatch = candidate.match(/^([\u4e00-\u9fa5]{3,8})之[\u4e00-\u9fa5]{2,}.*$/);
  if (zhiMatch && zhiMatch[1] && isValidStem(zhiMatch[1].trim())) {
    candidate = zhiMatch[1].trim();
  }
  return isValidStem(candidate) ? candidate : '';
}

function normalizeTitleKey(text: string): string {
  return text.toLowerCase().replace(/\s+/g, '');
}

function parseNumberToken(token: string): number {
  const parsed = Number(token);
  if (Number.isFinite(parsed) && parsed > 0) {
    return parsed;
  }
  const map: Record<string, number> = {
    '一': 1, '二': 2, '两': 2, '三': 3, '四': 4, '五': 5,
    '六': 6, '七': 7, '八': 8, '九': 9, '十': 10
  };
  return map[token] || 0;
}

function extractInstallmentNumber(title: string): number {
  const seasonMatch = title.match(/第\s*([一二三四五六七八九十两0-9]+)\s*[季部章篇辑期]|(?:Season|Part|S)\s*([0-9]+)/i);
  if (seasonMatch) {
    const n = parseNumberToken(seasonMatch[1] || seasonMatch[2] || '');
    if (n > 0) return n;
  }
  const numMatch = title.match(/^.{2,}?[\u4e00-\u9fa5A-Za-z]\s*([1-9]|1[0-9]|20)$/);
  if (numMatch && numMatch[1]) return Number(numMatch[1]) || 0;
  if (title.endsWith('Ⅰ')) return 1;
  if (title.endsWith('Ⅱ') || title.endsWith(' II')) return 2;
  if (title.endsWith('Ⅲ') || title.endsWith(' III')) return 3;
  if (title.endsWith('Ⅳ') || title.endsWith(' IV')) return 4;
  if (title.endsWith('Ⅴ') || title.endsWith(' V')) return 5;
  return 0;
}

function extractYearNumber(raw: string | undefined): number {
  if (!raw) return 0;
  const m = raw.match(/\b(19|20)\d{2}\b/);
  return m ? Number(m[0]) : 0;
}

// 仅归一化明确的季数后缀，保留剧场版、番外和副标题，避免同词干误认。
export function animeTitleKey(title: string, normalizeSeason: boolean = false): string {
  const clean = cleanSeriesTitle(title);
  if (normalizeSeason) {
    const suffix = clean.match(/(?:第\s*([一二三四五六七八九十两0-9]+)\s*季|(?:Season|S)\s*(\d+))$/i);
    if (suffix) {
      const season = parseNumberToken(suffix[1] || suffix[2]);
      if (season > 0) return normalizeTitleKey(clean.slice(0, -suffix[0].length)) + '第' + String(season) + '季';
    }
  }
  return normalizeTitleKey(clean);
}

export function matchSeriesRelation(
  currentTitle: string,
  currentYear: number,
  candidateTitle: string,
  candidateYear: number
): string {
  const cleanCurrent = cleanSeriesTitle(currentTitle);
  const cleanCandidate = cleanSeriesTitle(candidateTitle);
  if (!cleanCurrent || !cleanCandidate || normalizeTitleKey(cleanCurrent) === normalizeTitleKey(cleanCandidate)) {
    return '';
  }
  const stem = extractSeriesStem(cleanCurrent);
  if (!stem || !normalizeTitleKey(cleanCandidate).startsWith(normalizeTitleKey(stem))) {
    return '';
  }
  const suffix = cleanCandidate.slice(stem.length);
  const continuationPattern =
    /^(?:[\s·:：-]+.+|第\s*[一二三四五六七八九十百零两0-9]+\s*[季部章篇辑期].*|(?:Season|Part|S)\s*\d+.*|(?:[1-9]|1[0-9]|20)(?:$|[\s·:：之篇部季版].*)|[ⅠⅡⅢⅣⅤⅥⅦⅧⅨⅩ].*|(?:前传|外传|后传|续集|番外|特别篇|总集篇|剧场版|大电影|电影版|动画版|真人版).*)$/i;

  const valid = suffix.length === 0
    || (suffix.startsWith('之') && countCjk(stem) >= 3 && suffix.length >= 3)
    || continuationPattern.test(suffix);
  if (!valid) return '';

  if (cleanCandidate.includes('前传')) return '前传';
  if (cleanCandidate.includes('剧场版') || cleanCandidate.includes('大电影') || cleanCandidate.includes('电影版')) return '剧场版';
  if (cleanCandidate.includes('番外') || cleanCandidate.includes('特别篇')) return '番外';
  if (cleanCandidate.includes('外传')) return '衍生';
  if (cleanCandidate.includes('总集篇')) return '总集篇';

  const curNum = extractInstallmentNumber(cleanCurrent);
  const candNum = extractInstallmentNumber(cleanCandidate);
  if (curNum > 0 && candNum > 0 && curNum !== candNum) return candNum < curNum ? '前作' : '续集';
  if (curNum > 1 && candNum === 0 && normalizeTitleKey(cleanCandidate) === normalizeTitleKey(stem)) return '前作';
  if (curNum === 0 && candNum > 1 && normalizeTitleKey(cleanCurrent) === normalizeTitleKey(stem)) return '续集';
  if (currentYear > 0 && candidateYear > 0 && currentYear !== candidateYear) {
    return candidateYear < currentYear ? '前作' : '续集';
  }
  return '同系列';
}

export function relationPriority(label: string): number {
  if (label === '前传' || label === '前作') return 10;
  if (label === '续集') return 9;
  if (label === '主线') return 8;
  if (label === '剧场版' || label === '衍生') return 7;
  if (label === '番外') return 6;
  if (label === '总集篇') return 5;
  if (label === '同系列') return 3;
  return 1;
}

export function extractPrimaryCreators(director: string | undefined, actor: string | undefined, maxTotal: number = 2): string[] {
  const result: string[] = [];
  const seen: Set<string> = new Set<string>();
  const collect = (raw: string | undefined): void => {
    if (!raw || result.length >= maxTotal) return;
    const parts = raw.split(/[,，、/|·;；]/);
    for (let i = 0; i < parts.length && result.length < maxTotal; i++) {
      const name = parts[i].trim();
      if (name.length >= 2 && name.length <= 16 && !INVALID_CREATORS.has(name.toLowerCase()) && !seen.has(name)) {
        seen.add(name);
        result.push(name);
      }
    }
  };
  collect(director);
  collect(actor);
  return result;
}

export class RelatedNavigationHistory {
  private stack: string[] = [];
  private maxDepth: number;

  constructor(maxDepth: number = 8) {
    this.maxDepth = maxDepth;
  }

  canPop(): boolean {
    return this.stack.length > 0;
  }

  snapshot(): string[] {
    return this.stack.slice();
  }

  pushBeforeNavigating(currentMediaKey: string, targetMediaKey: string): boolean {
    const current = currentMediaKey.trim();
    const target = targetMediaKey.trim();
    if (!current || !target || current === target) return false;
    const existingTargetIdx = this.stack.indexOf(target);
    if (existingTargetIdx >= 0) {
      this.stack = this.stack.slice(0, existingTargetIdx);
      return true;
    }
    const existingCurrentIdx = this.stack.indexOf(current);
    if (existingCurrentIdx >= 0) {
      this.stack = this.stack.slice(0, existingCurrentIdx);
    }
    this.stack.push(current);
    if (this.stack.length > this.maxDepth) {
      this.stack.shift();
    }
    return true;
  }

  popPrevious(): string {
    return this.stack.pop() || '';
  }

  clear(): void {
    this.stack = [];
  }
}
