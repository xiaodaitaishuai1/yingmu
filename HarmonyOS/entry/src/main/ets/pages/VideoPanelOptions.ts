import type { CatalogDetail, CatalogEpisode } from '../common/network/VideoCatalog';
import { formatTime } from '../common/theme/CapsuleTheme';

export type ActiveVideoPanel = 'none' | 'episodes' | 'download' | 'menu' | 'speed' | 'resolution' | 'skip';

export interface PanelOptionItem {
  id: string;
  label: string;
  subtitle?: string;
  selected: boolean;
}

export interface PanelBuildContext {
  panel: ActiveVideoPanel;
  totalEpisodes: number;
  orderedEpisodes: CatalogEpisode[];
  selectedKey: string;
  speedLabel: string;
  activeResolution: string;
  skipIntroSec: number;
  skipOutroSec: number;
  currentTime: number;
  audioOnlyMode: boolean;
  reverseEpisodes: boolean;
}

export interface PanelSelectOutcome {
  nextPanel: ActiveVideoPanel;
  selectEpisode?: CatalogEpisode;
  speedLabel?: string;
  resolution?: string;
  skipIntroSec?: number;
  skipOutroSec?: number;
  audioOnlyMode?: boolean;
  reverseEpisodes?: boolean;
  hint?: string;
}

export function createEmptyCatalogDetail(): CatalogDetail {
  return { mediaKey: '', title: '视频详情', description: '', coverUrl: '', videoType: 0, episodes: [] };
}

export function orderEpisodesList(episodes: CatalogEpisode[], reverse: boolean): CatalogEpisode[] {
  if (!reverse) return episodes;
  const copy: CatalogEpisode[] = [];
  for (let i = episodes.length - 1; i >= 0; i--) {
    copy.push(episodes[i]);
  }
  return copy;
}

export function findEpisodeTitle(episodes: CatalogEpisode[], selectedKey: string): string {
  const ep = episodes.find((e: CatalogEpisode) => e.episodeKey === selectedKey);
  return ep ? ep.title : '';
}

export function findNextEpisode(episodes: CatalogEpisode[], selectedKey: string): CatalogEpisode | undefined {
  const idx = episodes.findIndex((e: CatalogEpisode) => e.episodeKey === selectedKey);
  return idx >= 0 && idx + 1 < episodes.length ? episodes[idx + 1] : undefined;
}

export function pickInitialEpisode(episodes: CatalogEpisode[], historyEpisodeKey: string | undefined): CatalogEpisode | undefined {
  return episodes.find((e: CatalogEpisode) => e.episodeKey === historyEpisodeKey) || episodes[0];
}

export function formatSkipSummary(skipIntroSec: number, skipOutroSec: number): string {
  if (skipIntroSec > 0 && skipOutroSec > 0) {
    return '片头 ' + String(skipIntroSec) + 's · 片尾 ' + String(skipOutroSec) + 's';
  }
  if (skipIntroSec > 0) return '片头 ' + String(skipIntroSec) + 's';
  if (skipOutroSec > 0) return '片尾 ' + String(skipOutroSec) + 's';
  return '未开启';
}

export function resolveVideoPanelTitle(panel: ActiveVideoPanel, totalEpisodes: number): string {
  if (panel === 'episodes') return '全部选集（' + String(totalEpisodes) + '）';
  if (panel === 'download') return '离线缓存选集';
  if (panel === 'speed') return '播放倍速';
  if (panel === 'resolution') return '清晰度';
  if (panel === 'skip') return '手动设置跳过片头片尾';
  return '播放菜单';
}

export function resolveVideoPanelSubtitle(panel: ActiveVideoPanel, fullscreen: boolean): string {
  if (panel !== 'download') return '';
  return fullscreen ? '点击剧集加入离线缓存' : '点击剧集加入离线缓存队列';
}

export function resolveVideoPanelActionLabel(panel: ActiveVideoPanel, reverseEpisodes: boolean, fullscreen: boolean): string {
  if (panel === 'episodes') return reverseEpisodes ? '切换为正序' : '切换为倒序';
  if (!fullscreen && panel === 'download') return '开始缓存当前选集';
  return '';
}

export function buildVideoPanelOptions(ctx: PanelBuildContext): PanelOptionItem[] {
  if (ctx.panel === 'episodes' || ctx.panel === 'download') {
    return ctx.orderedEpisodes.map((ep: CatalogEpisode): PanelOptionItem => ({
      id: ep.episodeKey,
      label: ep.title,
      selected: ep.episodeKey === ctx.selectedKey
    }));
  }
  if (ctx.panel === 'speed') {
    return ['0.75x', '1.0x', '1.25x', '1.75x', '2.0x'].map((s: string): PanelOptionItem => ({
      id: s,
      label: s,
      selected: ctx.speedLabel === s
    }));
  }
  if (ctx.panel === 'resolution') {
    return ['1080P', '720P', '480P'].map((r: string): PanelOptionItem => ({
      id: r,
      label: r,
      selected: ctx.activeResolution === r
    }));
  }
  if (ctx.panel === 'skip') {
    return [
      { id: 'intro_0', label: '关闭片头跳过', selected: ctx.skipIntroSec === 0 },
      { id: 'intro_90', label: '跳过片头 90s', selected: ctx.skipIntroSec === 90 },
      { id: 'intro_now', label: '以当前进度为片头', subtitle: formatTime(ctx.currentTime), selected: false },
      { id: 'outro_60', label: '跳过片尾 60s', selected: ctx.skipOutroSec === 60 }
    ];
  }
  return [
    { id: 'open_speed', label: '播放倍速', subtitle: ctx.speedLabel, selected: false },
    {
      id: 'open_skip',
      label: '跳过片头片尾',
      subtitle: formatSkipSummary(ctx.skipIntroSec, ctx.skipOutroSec),
      selected: ctx.skipIntroSec > 0 || ctx.skipOutroSec > 0
    },
    {
      id: 'toggle_audio',
      label: ctx.audioOnlyMode ? '切回视频画面' : '切换听视频',
      subtitle: ctx.audioOnlyMode ? '音频模式中' : '省电聆听',
      selected: ctx.audioOnlyMode
    },
    {
      id: 'toggle_order',
      label: ctx.reverseEpisodes ? '选集切回正序' : '选集倒序排列',
      selected: ctx.reverseEpisodes
    }
  ];
}

export function resolvePanelOptionSelection(
  id: string,
  panel: ActiveVideoPanel,
  episodes: CatalogEpisode[],
  currentTime: number,
  skipOutroSec: number,
  audioOnlyMode: boolean,
  reverseEpisodes: boolean
): PanelSelectOutcome {
  if (panel === 'episodes') {
    const ep = episodes.find((item: CatalogEpisode) => item.episodeKey === id);
    return ep ? { nextPanel: 'none', selectEpisode: ep } : { nextPanel: panel };
  }
  if (panel === 'download') {
    const ep = episodes.find((item: CatalogEpisode) => item.episodeKey === id);
    return { nextPanel: panel, hint: ep ? '已加入缓存队列：' + ep.title : undefined };
  }
  if (panel === 'speed') {
    return { nextPanel: 'none', speedLabel: id, hint: '已切换 ' + id + ' 倍速' };
  }
  if (panel === 'resolution') {
    return { nextPanel: 'none', resolution: id, hint: '已选择 ' + id };
  }
  if (panel === 'skip') {
    if (id === 'intro_0') return { nextPanel: panel, skipIntroSec: 0, hint: '已关闭跳过片头' };
    if (id === 'intro_90') return { nextPanel: panel, skipIntroSec: 90, hint: '已设置跳过片头 90 秒' };
    if (id === 'intro_now') {
      return { nextPanel: panel, skipIntroSec: Math.floor(currentTime), hint: '已记录片头点 ' + formatTime(currentTime) };
    }
    if (id === 'outro_60') {
      const nextOutro = skipOutroSec === 60 ? 0 : 60;
      return { nextPanel: panel, skipOutroSec: nextOutro, hint: nextOutro > 0 ? '已开启跳过片尾 60 秒' : '已关闭跳过片尾' };
    }
    return { nextPanel: panel };
  }
  if (id === 'open_speed') return { nextPanel: 'speed' };
  if (id === 'open_skip') return { nextPanel: 'skip' };
  if (id === 'toggle_audio') {
    const nextAudio = !audioOnlyMode;
    return { nextPanel: 'none', audioOnlyMode: nextAudio, hint: nextAudio ? '已切换至听视频模式' : '已切回视频画面' };
  }
  if (id === 'toggle_order') {
    const nextReverse = !reverseEpisodes;
    return { nextPanel: 'none', reverseEpisodes: nextReverse, hint: nextReverse ? '已切换选集倒序' : '已切换选集正序' };
  }
  return { nextPanel: panel };
}
