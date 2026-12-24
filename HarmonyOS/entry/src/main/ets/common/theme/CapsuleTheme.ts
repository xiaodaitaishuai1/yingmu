export interface ThemePalette {
  pageBg: string;
  pageBgTransparent: string;
  surface: string;
  surface2: string;
  outline: string;
  textPrimary: string;
  textSecondary: string;
  accent: string;
  accentText: string;
  accentSoft: string;
  skeletonBase: string;
  skeletonHighlight: string;
  dockBg: string;
  dockOutline: string;
  dockActiveBg: string;
  dockActiveFg: string;
  dockInactive: string;
  dockSearchBg: string;
  dockSearchFg: string;
  dockSearchOutline: string;
  scrim: string;
  danger: string;
  badgeBg: string;
}

export interface RadiusTokens {
  sm: number;
  md: number;
  lg: number;
  xl: number;
  sheet: number;
  pill: number;
}

export interface SpaceTokens {
  xs: number;
  sm: number;
  md: number;
  lg: number;
  section: number;
  pageX: number;
  cardPad: number;
}

export const LIGHT_PALETTE: ThemePalette = {
  pageBg: '#F3F2F0',
  pageBgTransparent: '#00F3F2F0',
  surface: '#FFFFFF',
  surface2: '#E7E5E2',
  outline: '#1418181B',
  textPrimary: '#18181B',
  textSecondary: '#6B7280',
  accent: '#FF7A1A',
  accentText: '#D45800',
  accentSoft: '#1FFF7A1A',
  skeletonBase: '#E6E4E0',
  skeletonHighlight: '#F5F4F2',
  dockBg: '#E6FFFFFF',
  dockOutline: '#1418181B',
  dockActiveBg: '#FF7A1A',
  dockActiveFg: '#FFFFFF',
  dockInactive: '#6B7280',
  dockSearchBg: '#F0FFFFFF',
  dockSearchFg: '#FF7A1A',
  dockSearchOutline: '#42FF7A1A',
  scrim: '#5C000000',
  danger: '#EF4444',
  badgeBg: '#B312141A'
};

export const DARK_PALETTE: ThemePalette = {
  pageBg: '#0C0D10',
  pageBgTransparent: '#000C0D10',
  surface: '#16181E',
  surface2: '#22252E',
  outline: '#12FFFFFF',
  textPrimary: '#F4F5F7',
  textSecondary: '#9CA3AF',
  accent: '#FF7A1A',
  accentText: '#FF9447',
  accentSoft: '#29FF7A1A',
  skeletonBase: '#1D2028',
  skeletonHighlight: '#292E3A',
  dockBg: '#E6181B22',
  dockOutline: '#17FFFFFF',
  dockActiveBg: '#38FF7A1A',
  dockActiveFg: '#FF9447',
  dockInactive: '#949BA8',
  dockSearchBg: '#FF7A1A',
  dockSearchFg: '#FFFFFF',
  dockSearchOutline: '#42FF7A1A',
  scrim: '#5C000000',
  danger: '#EF4444',
  badgeBg: '#CC0C0D10'
};

export const RADIUS: RadiusTokens = {
  sm: 10,
  md: 14,
  lg: 18,
  xl: 22,
  sheet: 24,
  pill: 999
};

export const SPACE: SpaceTokens = {
  xs: 6,
  sm: 8,
  md: 10,
  lg: 14,
  section: 16,
  pageX: 16,
  cardPad: 12
};

export function paletteFor(darkMode: boolean): ThemePalette {
  return darkMode ? DARK_PALETTE : LIGHT_PALETTE;
}

export function formatTime(seconds: number): string {
  if (!Number.isFinite(seconds) || seconds <= 0) {
    return '00:00';
  }
  const total = Math.floor(seconds);
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const secs = total % 60;
  const mm = minutes < 10 ? '0' + String(minutes) : String(minutes);
  const ss = secs < 10 ? '0' + String(secs) : String(secs);
  if (hours > 0) {
    return String(hours) + ':' + mm + ':' + ss;
  }
  return mm + ':' + ss;
}

export function progressRatio(position: number, duration: number): number {
  if (!Number.isFinite(position) || !Number.isFinite(duration) || duration <= 0 || position <= 0) {
    return 0;
  }
  const ratio = position / duration;
  if (ratio >= 1) {
    return 1;
  }
  return ratio;
}

export function isAnimeVideo(videoType: number, title: string = ''): boolean {
  if (videoType === 4 || videoType === 2) {
    return true;
  }
  return /番剧|动漫|动画|新番/.test(title);
}
