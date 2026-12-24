import { ActiveVideoPanel } from '../pages/VideoPanelOptions';
import { PlayerControlsOverlay } from './PlayerControlsOverlay';

@Component
export struct VideoPlayerStage {
  @Prop source: string = '';
  @Prop title: string = '';
  @Prop playing: boolean = false;
  @Prop currentTime: number = 0;
  @Prop totalDuration: number = 0;
  @Prop showControls: boolean = true;
  @Prop fullscreen: boolean = false;
  @Prop screenLocked: boolean = false;
  @Prop audioOnlyMode: boolean = false;
  @Prop playbackRate: PlaybackSpeed = PlaybackSpeed.Speed_Forward_1_00_X;
  @Prop speedLabel: string = '1.0x';
  @Prop activeResolution: string = '1080P';
  @Prop toastHint: string = '';
  @Prop playerHeightVp: number = 210;
  controller: VideoController = new VideoController();
  onVideoStart: () => void = () => {};
  onVideoPrepared: (duration: number) => void = () => {};
  onVideoUpdate: (time: number) => void = () => {};
  onVideoSeeked: (time: number) => void = () => {};
  onVideoPause: () => void = () => {};
  onVideoFinish: () => void = () => {};
  onVideoError: () => void = () => {};
  onToggleControls: () => void = () => {};
  onBack: () => void = () => {};
  onPip: () => void = () => {};
  onToggleAudioOnly: () => void = () => {};
  onOpenPanel: (panel: ActiveVideoPanel) => void = () => {};
  onTogglePlayPause: () => void = () => {};
  onNextEpisode: () => void = () => {};
  onSeek: (val: number) => void = () => {};
  onToggleFullscreen: () => void = () => {};
  onToggleLock: () => void = () => {};

  build() {
    Stack({ alignContent: Alignment.Center }) {
      if (this.source) {
        Video({ src: this.source, controller: this.controller, currentProgressRate: this.playbackRate })
          .width('100%')
          .height('100%')
          .autoPlay(true)
          .controls(false)
          .opacity(this.audioOnlyMode ? 0.08 : 1)
          .onStart(() => this.onVideoStart())
          .onPrepared((event) => this.onVideoPrepared(event.duration))
          .onUpdate((event) => this.onVideoUpdate(event.time))
          .onSeeked((event) => this.onVideoSeeked(event.time))
          .onPause(() => this.onVideoPause())
          .onFinish(() => this.onVideoFinish())
          .onError(() => this.onVideoError());
      }

      PlayerControlsOverlay({
        title: this.title,
        playing: this.playing,
        currentTime: this.currentTime,
        totalDuration: this.totalDuration,
        showControls: this.showControls,
        fullscreen: this.fullscreen,
        screenLocked: this.screenLocked,
        audioOnlyMode: this.audioOnlyMode,
        speedLabel: this.speedLabel,
        activeResolution: this.activeResolution,
        toastHint: this.toastHint,
        onToggleControls: () => this.onToggleControls(),
        onBack: () => this.onBack(),
        onPip: () => this.onPip(),
        onToggleAudioOnly: () => this.onToggleAudioOnly(),
        onOpenMenu: () => this.onOpenPanel('menu'),
        onTogglePlayPause: () => this.onTogglePlayPause(),
        onNextEpisode: () => this.onNextEpisode(),
        onSeek: (val: number) => this.onSeek(val),
        onOpenEpisodes: () => this.onOpenPanel('episodes'),
        onOpenSpeed: () => this.onOpenPanel('speed'),
        onOpenResolution: () => this.onOpenPanel('resolution'),
        onToggleFullscreen: () => this.onToggleFullscreen(),
        onToggleLock: () => this.onToggleLock()
      });
    }
    .width('100%')
    .height(this.fullscreen ? '100%' : this.playerHeightVp)
    .backgroundColor('#000000');
  }
}
