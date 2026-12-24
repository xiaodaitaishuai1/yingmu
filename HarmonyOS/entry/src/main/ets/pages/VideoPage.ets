import { router, window } from '@kit.ArkUI';
import { hilog } from '@kit.PerformanceAnalysisKit';
import { RelatedVideoItem } from '../common/network/AnimeRelatedCatalog';
import { HomeRepository } from '../common/network/HomeRepository';
import { RelatedNavigationHistory } from '../common/network/SeriesRelationPolicy';
import { CatalogDetail, CatalogEpisode } from '../common/network/VideoCatalog';
import { PersonalStore } from '../common/storage/PersonalStore';
import { PersonalRecord, resumePosition } from '../common/storage/RecordPolicy';
import { paletteFor, ThemePalette } from '../common/theme/CapsuleTheme';
import { VideoDetailBody } from '../components/VideoDetailBody';
import { SheetOption, VideoPanelOverlay } from '../components/VideoDialogs';
import { VideoPlayerStage } from '../components/VideoPlayerStage';
import { VideoPageSession } from './VideoPageSession';
import {
  ActiveVideoPanel, buildVideoPanelOptions, createEmptyCatalogDetail,
  findEpisodeTitle, findNextEpisode, orderEpisodesList, pickInitialEpisode,
  resolvePanelOptionSelection, resolveVideoPanelActionLabel,
  resolveVideoPanelSubtitle, resolveVideoPanelTitle
} from './VideoPanelOptions';

interface VideoRoute {
  mediaKey: string;
}

@Entry
@Component
struct VideoPage {
  @StorageLink('darkMode') darkMode: boolean = true;
  @State detail: CatalogDetail = createEmptyCatalogDetail();
  @State message: string = '正在加载详情…';
  @State source: string = '';
  @State selectedKey: string = '';
  @State loading: boolean = false;
  @State favorite: boolean = false;
  @State savingFavorite: boolean = false;
  @State playing: boolean = false;
  @State currentTime: number = 0;
  @State totalDuration: number = 0;
  @State showControls: boolean = true;
  @State fullscreen: boolean = false;
  @State screenLocked: boolean = false;
  @State audioOnlyMode: boolean = false;
  @State playbackRate: PlaybackSpeed = PlaybackSpeed.Speed_Forward_1_00_X;
  @State speedLabel: string = '1.0x';
  @State activeResolution: string = '1080P';
  @State reverseEpisodes: boolean = false;
  @State skipIntroSec: number = 0;
  @State skipOutroSec: number = 0;
  @State activePanel: ActiveVideoPanel = 'none';
  @State toastHint: string = '';
  @State playerHeightVp: number = 210;
  @State seriesItems: RelatedVideoItem[] = [];
  @State recommendations: RelatedVideoItem[] = [];
  private playbackPosition: number | undefined = undefined;
  private duration: number = 0;
  private lastSaved: number = 0;
  private resume: number = 0;
  private outroSkippedKey: string = '';
  private repository: HomeRepository = new HomeRepository();
  private controller: VideoController = new VideoController();
  private detailScroller: Scroller = new Scroller();
  private relatedHistory: RelatedNavigationHistory = new RelatedNavigationHistory();
  private session: VideoPageSession = new VideoPageSession();
  private visible: boolean = false;
  private pendingSource: string = '';
  private failedEpisodeKeys: Set<string> = new Set<string>();
  private hintTimerId: number = -1;

  aboutToAppear() {
    this.session.activate();
    this.savingFavorite = false;
    const params = router.getParams() as VideoRoute;
    this.loadDetail(params ? params.mediaKey : '');
  }

  aboutToDisappear() {
    if (this.fullscreen) this.applyFullscreen(false);
    this.saveProgress();
    this.session.deactivate();
    this.visible = false;
    this.pendingSource = '';
    this.clearHintTimer();
    this.controller.stop();
  }

  onPageShow() {
    this.visible = true;
    if (this.pendingSource) { this.source = this.pendingSource; this.pendingSource = ''; this.message = ''; }
  }

  onPageHide() { this.visible = false; this.saveProgress(); this.controller.pause(); this.playing = false; }

  onBackPress(): boolean {
    if (this.activePanel !== 'none') { this.activePanel = 'none'; return true; }
    if (this.fullscreen) { this.applyFullscreen(false); return true; }
    return this.navigateBackToPreviousVideo();
  }

  private handleBackAction(): void { if (!this.onBackPress()) router.back(); }

  private theme(): ThemePalette { return paletteFor(this.darkMode); }

  private clearHintTimer(): void {
    if (this.hintTimerId >= 0) {
      clearTimeout(this.hintTimerId);
      this.hintTimerId = -1;
    }
  }

  private showHint(text: string): void {
    this.clearHintTimer();
    this.toastHint = text;
    this.hintTimerId = setTimeout(() => {
      this.hintTimerId = -1;
      if (this.session.isActive() && this.toastHint === text) this.toastHint = '';
    }, 2200);
  }

  private applyFullscreen(enable: boolean): void {
    this.fullscreen = enable;
    this.activePanel = 'none';
    if (!enable) this.screenLocked = false;
    try {
      window.getLastWindow(getContext(this)).then((win: window.Window) => {
        win.setPreferredOrientation(enable ? window.Orientation.LANDSCAPE : window.Orientation.PORTRAIT).catch(() => {});
        win.setWindowSystemBarEnable(enable ? [] : ['status', 'navigation']).catch(() => {});
      }).catch(() => {});
    } catch (err) {
      hilog.warn(0x0000, 'VideoPage', 'Window orientation switch unavailable: %{public}s', String(err).slice(0, 120));
    }
  }

  private record(): PersonalRecord {
    return {
      mediaKey: this.detail.mediaKey, title: this.detail.title, coverUrl: this.detail.coverUrl,
      episodeKey: this.selectedKey, position: this.playbackPosition ?? 0, duration: this.duration, updatedAt: Date.now()
    };
  }

  private async saveProgress(): Promise<void> {
    if (!this.detail.mediaKey || !this.selectedKey || this.playbackPosition === undefined) return;
    try {
      await PersonalStore.history(this.record());
    } catch (err) {
      hilog.warn(0x0000, 'VideoPage', 'Unable to save playback progress: %{public}s', String(err).slice(0, 120));
      if (this.session.isActive() && !this.message) this.message = '观看记录保存失败';
    }
  }

  private async toggleFavorite(): Promise<void> {
    if (this.savingFavorite) return;
    this.savingFavorite = true;
    try {
      const favorite = await PersonalStore.favorite(this.record());
      if (this.session.isActive()) {
        this.favorite = favorite;
        if (this.message === '收藏保存失败，请重试') this.message = '';
        this.showHint(favorite ? '已加入收藏' : '已取消收藏');
      }
    } catch (err) {
      hilog.warn(0x0000, 'VideoPage', 'Unable to save favorite: %{public}s', String(err).slice(0, 120));
      if (this.session.isActive()) this.message = '收藏保存失败，请重试';
    } finally {
      if (this.session.isActive()) this.savingFavorite = false;
    }
  }

  private async loadDetail(mediaKey?: string): Promise<void> {
    const tokens = this.session.beginDetailLoad(mediaKey);
    if (!tokens.mediaKey) {
      this.message = '缺少视频标识';
      return;
    }
    this.loading = true;
    this.seriesItems = [];
    this.recommendations = [];
    this.message = '正在加载详情…';
    try {
      const detail = await this.repository.detail(tokens.mediaKey);
      if (!this.session.isCurrentDetail(tokens.detailSeq)) return;
      this.detail = detail;
      this.loading = false;
      this.favorite = PersonalStore.read('favorites').some((r: PersonalRecord) => r.mediaKey === detail.mediaKey);
      this.message = detail.episodes.length ? '请选择剧集播放' : '暂无可播放剧集';
      this.loadRelatedForDetail(detail, tokens.relatedSeq);
      const previous = PersonalStore.read('history').find((r: PersonalRecord) => r.mediaKey === detail.mediaKey);
      const episode = pickInitialEpisode(detail.episodes, previous?.episodeKey);
      if (episode) await this.selectEpisode(episode);
    } catch (error) {
      if (this.session.isCurrentDetail(tokens.detailSeq)) {
        this.message = '详情加载失败：' + String(error).slice(0, 100);
      }
    } finally {
      if (this.session.isCurrentDetail(tokens.detailSeq)) this.loading = false;
    }
  }

  private async loadRelatedForDetail(target: CatalogDetail, relatedSeq: number): Promise<void> {
    try {
      const feed = await this.repository.relatedFeed(target, 12);
      if (!this.session.isCurrentRelated(relatedSeq, this.detail.mediaKey, target.mediaKey)) return;
      this.seriesItems = feed.seriesItems;
      this.recommendations = feed.recommendations;
    } catch (err) {
      hilog.warn(0x0000, 'VideoPage', 'Related feed load failed for %{public}s: %{public}s', target.mediaKey, String(err).slice(0, 160));
    }
  }

  private async openRelatedVideo(targetKey: string): Promise<void> {
    const nextKey = targetKey.trim();
    if (!nextKey || nextKey === this.detail.mediaKey) return;
    await this.saveProgress();
    if (this.detail.mediaKey) this.relatedHistory.pushBeforeNavigating(this.detail.mediaKey, nextKey);
    this.switchInPlaceToMedia(nextKey);
  }

  private navigateBackToPreviousVideo(): boolean {
    if (!this.relatedHistory.canPop()) return false;
    const previousKey = this.relatedHistory.popPrevious();
    if (!previousKey) return false;
    this.saveProgress();
    this.switchInPlaceToMedia(previousKey);
    return true;
  }

  private switchInPlaceToMedia(nextKey: string): void {
    this.source = '';
    this.pendingSource = '';
    this.selectedKey = '';
    this.playing = false;
    this.detail = createEmptyCatalogDetail();
    this.seriesItems = [];
    this.recommendations = [];
    this.controller.stop();
    this.detailScroller.scrollEdge(Edge.Top);
    this.loadDetail(nextKey);
  }

  private async selectEpisode(episode: CatalogEpisode): Promise<void> {
    const previousProgress = this.saveProgress();
    const episodeSeq = this.session.beginEpisodeLoad();
    this.source = '';
    this.pendingSource = '';
    this.clearHintTimer();
    this.controller.stop();
    this.selectedKey = episode.episodeKey;
    if (episode.resolution) this.activeResolution = episode.resolution;
    this.playbackPosition = undefined;
    this.currentTime = 0;
    this.totalDuration = 0;
    this.duration = 0;
    this.lastSaved = 0;
    this.outroSkippedKey = '';
    this.playing = false;
    this.message = '正在解析播放地址…';
    try {
      const source = await this.repository.playback(this.detail, episode, this.failedEpisodeKeys.has(episode.episodeKey));
      await previousProgress;
      if (!this.session.isCurrentEpisode(episodeSeq)) return;
      const previous = PersonalStore.read('history').find((r: PersonalRecord) => r.mediaKey === this.detail.mediaKey);
      this.resume = resumePosition(previous, episode.episodeKey);
      if (this.visible) {
        this.source = source;
        this.message = '';
      } else {
        this.pendingSource = source;
      }
    } catch (error) {
      if (this.session.isCurrentEpisode(episodeSeq)) {
        this.playing = false;
        this.failedEpisodeKeys.add(episode.episodeKey);
        this.message = '播放加载失败：' + String(error).slice(0, 100);
      }
    }
  }

  private togglePlayPause(): void {
    if (!this.source) return;
    if (this.playing) this.controller.pause();
    else this.controller.start();
    this.playing = !this.playing;
  }

  private playNextEpisode(): void {
    const nextEp = findNextEpisode(this.detail.episodes, this.selectedKey);
    if (nextEp) this.selectEpisode(nextEp);
    else this.showHint('已是最后一集');
  }

  private applySpeedLabel(label: string): void {
    this.speedLabel = label;
    if (label === '0.75x') this.playbackRate = PlaybackSpeed.Speed_Forward_0_75_X;
    else if (label === '1.25x') this.playbackRate = PlaybackSpeed.Speed_Forward_1_25_X;
    else if (label === '1.75x') this.playbackRate = PlaybackSpeed.Speed_Forward_1_75_X;
    else if (label === '2.0x') this.playbackRate = PlaybackSpeed.Speed_Forward_2_00_X;
    else this.playbackRate = PlaybackSpeed.Speed_Forward_1_00_X;
  }

  private toggleAudioOnly(): void {
    this.audioOnlyMode = !this.audioOnlyMode;
    this.showHint(this.audioOnlyMode ? '已切换至听视频模式' : '已切回视频画面');
  }

  private panelOptions(): SheetOption[] {
    return buildVideoPanelOptions({
      panel: this.activePanel, totalEpisodes: this.detail.episodes.length,
      orderedEpisodes: orderEpisodesList(this.detail.episodes, this.reverseEpisodes),
      selectedKey: this.selectedKey, speedLabel: this.speedLabel,
      activeResolution: this.activeResolution, skipIntroSec: this.skipIntroSec,
      skipOutroSec: this.skipOutroSec, currentTime: this.currentTime,
      audioOnlyMode: this.audioOnlyMode, reverseEpisodes: this.reverseEpisodes
    }) as SheetOption[];
  }

  private handlePanelSelect(id: string): void {
    const outcome = resolvePanelOptionSelection(
      id, this.activePanel, this.detail.episodes, this.currentTime,
      this.skipOutroSec, this.audioOnlyMode, this.reverseEpisodes
    );
    this.activePanel = outcome.nextPanel;
    if (outcome.selectEpisode) this.selectEpisode(outcome.selectEpisode);
    if (outcome.speedLabel !== undefined) this.applySpeedLabel(outcome.speedLabel);
    if (outcome.resolution !== undefined) this.activeResolution = outcome.resolution;
    if (outcome.skipIntroSec !== undefined) this.skipIntroSec = outcome.skipIntroSec;
    if (outcome.skipOutroSec !== undefined) this.skipOutroSec = outcome.skipOutroSec;
    if (outcome.audioOnlyMode !== undefined) this.audioOnlyMode = outcome.audioOnlyMode;
    if (outcome.reverseEpisodes !== undefined) this.reverseEpisodes = outcome.reverseEpisodes;
    if (outcome.hint) this.showHint(outcome.hint);
  }

  private handlePanelPrimaryAction(): void {
    if (this.activePanel === 'episodes') {
      this.reverseEpisodes = !this.reverseEpisodes;
      this.showHint(this.reverseEpisodes ? '已切换选集倒序' : '已切换选集正序');
    } else if (!this.fullscreen && this.activePanel === 'download') {
      this.showHint('已开始缓存当前选集');
      this.activePanel = 'none';
    }
  }

  private handleVideoPrepared(duration: number): void {
    if (!this.session.isActive() || !this.source) return;
    this.failedEpisodeKeys.delete(this.selectedKey);
    this.duration = duration;
    this.totalDuration = duration;
    const targetStart = this.resume > 0 ? this.resume : this.skipIntroSec;
    if (targetStart > 0 && targetStart < duration) {
      this.controller.setCurrentTime(targetStart, SeekMode.Accurate);
      this.resume = 0;
    }
  }

  private handleVideoUpdate(time: number): void {
    if (!this.session.isActive() || !this.source || time <= 0) return;
    this.playbackPosition = time;
    this.currentTime = time;
    if (this.skipOutroSec > 0 && this.duration > this.skipOutroSec + 5 &&
      time >= this.duration - this.skipOutroSec && this.outroSkippedKey !== this.selectedKey) {
      this.outroSkippedKey = this.selectedKey;
      const nextEp = findNextEpisode(this.detail.episodes, this.selectedKey);
      if (nextEp) {
        this.showHint('已自动跳过片尾');
        this.selectEpisode(nextEp);
        return;
      }
      this.controller.setCurrentTime(this.duration, SeekMode.Accurate);
    }
    if (Date.now() - this.lastSaved >= 5000) {
      this.lastSaved = Date.now();
      this.saveProgress();
    }
  }

  build() {
    Stack({ alignContent: Alignment.Center }) {
      Column() {
        VideoPlayerStage({
          source: this.source,
          title: this.detail.title + (findEpisodeTitle(this.detail.episodes, this.selectedKey) ? ' · ' + findEpisodeTitle(this.detail.episodes, this.selectedKey) : ''),
          playing: this.playing,
          currentTime: this.currentTime,
          totalDuration: this.totalDuration,
          showControls: this.showControls,
          fullscreen: this.fullscreen,
          screenLocked: this.screenLocked,
          audioOnlyMode: this.audioOnlyMode,
          playbackRate: this.playbackRate,
          speedLabel: this.speedLabel,
          activeResolution: this.activeResolution,
          toastHint: this.toastHint,
          playerHeightVp: this.playerHeightVp,
          controller: this.controller,
          onVideoStart: () => {
            if (!this.visible) { this.controller.pause(); this.playing = false; }
            else { this.playing = true; }
          },
          onVideoPrepared: (dur: number) => this.handleVideoPrepared(dur),
          onVideoUpdate: (t: number) => this.handleVideoUpdate(t),
          onVideoSeeked: (t: number) => {
            if (!this.session.isActive() || !this.source || t < 0) return;
            this.playbackPosition = t;
            this.currentTime = t;
            this.lastSaved = Date.now();
            this.saveProgress();
          },
          onVideoPause: () => {
            this.playing = false;
            if (this.session.isActive() && this.source) this.saveProgress();
          },
          onVideoFinish: () => {
            this.playing = false;
            if (this.session.isActive() && this.source) { this.playbackPosition = this.duration; this.saveProgress(); }
          },
          onVideoError: () => {
            this.playing = false;
            if (this.session.isActive() && this.source) {
              this.failedEpisodeKeys.add(this.selectedKey);
              this.message = '视频播放失败，请重新选择剧集重试';
            }
          },
          onToggleControls: () => { this.showControls = !this.showControls; },
          onBack: () => this.handleBackAction(),
          onPip: () => { this.showHint('小窗画中画待系统权限开启'); },
          onToggleAudioOnly: () => this.toggleAudioOnly(),
          onOpenPanel: (panel: ActiveVideoPanel) => { this.activePanel = panel; },
          onTogglePlayPause: () => this.togglePlayPause(),
          onNextEpisode: () => this.playNextEpisode(),
          onSeek: (val: number) => { this.controller.setCurrentTime(val, SeekMode.Accurate); this.currentTime = val; },
          onToggleFullscreen: () => this.applyFullscreen(!this.fullscreen),
          onToggleLock: () => {
            this.screenLocked = !this.screenLocked;
            this.showHint(this.screenLocked ? '已锁定屏幕' : '已解锁屏幕');
          }
        });

        if (!this.fullscreen) {
          VideoDetailBody({
            darkMode: this.darkMode,
            detail: this.detail,
            orderedEpisodes: orderEpisodesList(this.detail.episodes, this.reverseEpisodes),
            selectedKey: this.selectedKey,
            currentEpisodeTitle: findEpisodeTitle(this.detail.episodes, this.selectedKey),
            message: this.message,
            loading: this.loading,
            favorite: this.favorite,
            savingFavorite: this.savingFavorite,
            audioOnlyMode: this.audioOnlyMode,
            activeResolution: this.activeResolution,
            seriesItems: this.seriesItems,
            recommendations: this.recommendations,
            bodyScroller: this.detailScroller,
            onRetryDetail: () => this.loadDetail(),
            onToggleFavorite: () => this.toggleFavorite(),
            onToggleAudioOnly: () => this.toggleAudioOnly(),
            onShare: () => { this.showHint('已复制影片标题：' + this.detail.title); },
            onOpenDownload: () => { this.activePanel = 'download'; },
            onOpenResolution: () => { this.activePanel = 'resolution'; },
            onOpenAllEpisodes: () => { this.activePanel = 'episodes'; },
            onSelectEpisode: (ep: CatalogEpisode) => this.selectEpisode(ep),
            onSelectRelatedVideo: (key: string) => this.openRelatedVideo(key)
          });
        }
      }
      .width('100%')
      .height('100%')
      .backgroundColor(this.theme().pageBg)
      .onAreaChange((_oldVal, newVal) => {
        const w = Number(newVal.width);
        if (w > 0) this.playerHeightVp = Math.round(w * 9 / 16);
      });

      if (this.activePanel !== 'none') {
        VideoPanelOverlay({
          darkMode: this.darkMode,
          fullscreen: this.fullscreen,
          title: resolveVideoPanelTitle(this.activePanel, this.detail.episodes.length),
          subtitle: resolveVideoPanelSubtitle(this.activePanel, this.fullscreen),
          actionLabel: resolveVideoPanelActionLabel(this.activePanel, this.reverseEpisodes, this.fullscreen),
          options: this.panelOptions(),
          onClose: () => { this.activePanel = 'none'; },
          onSelectOption: (id: string) => this.handlePanelSelect(id),
          onAction: () => this.handlePanelPrimaryAction()
        });
      }
    }
    .width('100%')
    .height('100%');
  }
}
