import { formatTime, RADIUS, SPACE } from '../common/theme/CapsuleTheme';

@Component
export struct PlayerControlsOverlay {
  @Prop title: string = '';
  @Prop playing: boolean = true;
  @Prop currentTime: number = 0;
  @Prop totalDuration: number = 0;
  @Prop showControls: boolean = true;
  @Prop fullscreen: boolean = false;
  @Prop screenLocked: boolean = false;
  @Prop audioOnlyMode: boolean = false;
  @Prop speedLabel: string = '1.0x';
  @Prop activeResolution: string = '1080P';
  @Prop toastHint: string = '';
  onToggleControls: () => void = () => {};
  onBack: () => void = () => {};
  onPip: () => void = () => {};
  onToggleAudioOnly: () => void = () => {};
  onOpenMenu: () => void = () => {};
  onTogglePlayPause: () => void = () => {};
  onNextEpisode: () => void = () => {};
  onSeek: (val: number) => void = () => {};
  onOpenEpisodes: () => void = () => {};
  onOpenSpeed: () => void = () => {};
  onOpenResolution: () => void = () => {};
  onToggleFullscreen: () => void = () => {};
  onToggleLock: () => void = () => {};

  build() {
    Stack({ alignContent: Alignment.Center }) {
      if (this.audioOnlyMode) {
        Column({ space: SPACE.sm }) {
          Text('♪ 听视频模式')
            .fontSize(15)
            .fontWeight(FontWeight.Bold)
            .fontColor('#FFFFFF');
          Text(this.title)
            .fontSize(12)
            .fontColor('#D1D5DB')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis });
        }
        .padding({ left: 16, right: 16, top: 10, bottom: 10 })
        .borderRadius(RADIUS.lg)
        .backgroundColor('#9916181E');
      }

      // 纯净点击热区（中央无大播放按钮）
      Column()
        .width('100%')
        .height('100%')
        .onClick(() => this.onToggleControls());

      if (this.showControls && !this.screenLocked) {
        Column() {
          // 顶栏：竖屏仅左上返回（无标题）+ 右上小窗/菜单；全屏左上返回+标题 + 右上听视频/菜单
          Row({ space: SPACE.sm }) {
            Text('‹')
              .fontSize(24)
              .fontWeight(FontWeight.Medium)
              .fontColor('#FFFFFF')
              .width(36)
              .height(36)
              .textAlign(TextAlign.Center)
              .borderRadius(RADIUS.pill)
              .backgroundColor('#660C0D10')
              .onClick(() => this.onBack());

            if (this.fullscreen) {
              Text(this.title)
                .fontSize(15)
                .fontWeight(FontWeight.Bold)
                .fontColor('#FFFFFF')
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .layoutWeight(1);
            } else {
              Blank();
            }

            if (this.fullscreen) {
              Text('♪')
                .fontSize(16)
                .fontColor(this.audioOnlyMode ? '#FF9447' : '#FFFFFF')
                .width(36)
                .height(36)
                .textAlign(TextAlign.Center)
                .borderRadius(RADIUS.pill)
                .backgroundColor('#660C0D10')
                .onClick(() => this.onToggleAudioOnly());
            } else {
              Text('⧉')
                .fontSize(15)
                .fontColor('#FFFFFF')
                .width(36)
                .height(36)
                .textAlign(TextAlign.Center)
                .borderRadius(RADIUS.pill)
                .backgroundColor('#660C0D10')
                .onClick(() => this.onPip());
            }

            Text('⋯')
              .fontSize(18)
              .fontColor('#FFFFFF')
              .width(36)
              .height(36)
              .textAlign(TextAlign.Center)
              .borderRadius(RADIUS.pill)
              .backgroundColor('#660C0D10')
              .onClick(() => this.onOpenMenu());
          }
          .width('100%')
          .padding({ left: 12, right: 12, top: 10, bottom: 8 })
          .linearGradient({
            direction: GradientDirection.Bottom,
            colors: [['#99000000', 0.0], ['#00000000', 1.0]]
          });

          Blank();

          // 底栏：左下白色小播放键 + 品牌橙进度条 + 右下全屏（竖屏无分辨率按钮；全屏含选集/倍速/清晰度/退出全屏）
          Row({ space: SPACE.sm }) {
            Text(this.playing ? '❚❚' : '▶')
              .fontSize(13)
              .fontColor('#FFFFFF')
              .width(32)
              .height(32)
              .textAlign(TextAlign.Center)
              .onClick(() => this.onTogglePlayPause());

            if (this.fullscreen) {
              Text('⏭')
                .fontSize(14)
                .fontColor('#FFFFFF')
                .width(32)
                .height(32)
                .textAlign(TextAlign.Center)
                .onClick(() => this.onNextEpisode());
            }

            Text(formatTime(this.currentTime))
              .fontSize(11)
              .fontColor('#F4F5F7');

            Slider({
              value: this.currentTime,
              min: 0,
              max: this.totalDuration > 0 ? this.totalDuration : 100
            })
              .layoutWeight(1)
              .trackColor('#4DFFFFFF')
              .selectedColor('#FF7A1A')
              .blockColor('#FFFFFF')
              .trackThickness(3)
              .onChange((val: number, mode: SliderChangeMode) => {
                if (mode === SliderChangeMode.End || mode === SliderChangeMode.Click) {
                  this.onSeek(val);
                }
              });

            Text(formatTime(this.totalDuration))
              .fontSize(11)
              .fontColor('#D1D5DB');

            if (this.fullscreen) {
              Text('选集')
                .fontSize(12)
                .fontColor('#FFFFFF')
                .padding({ left: 6, right: 6, top: 4, bottom: 4 })
                .onClick(() => this.onOpenEpisodes());
              Text(this.speedLabel)
                .fontSize(12)
                .fontColor('#FFFFFF')
                .padding({ left: 6, right: 6, top: 4, bottom: 4 })
                .onClick(() => this.onOpenSpeed());
              Text(this.activeResolution)
                .fontSize(12)
                .fontColor('#FFFFFF')
                .padding({ left: 6, right: 6, top: 4, bottom: 4 })
                .onClick(() => this.onOpenResolution());
            }

            Text(this.fullscreen ? '⤡' : '⤢')
              .fontSize(16)
              .fontColor('#FFFFFF')
              .width(34)
              .height(34)
              .textAlign(TextAlign.Center)
              .onClick(() => this.onToggleFullscreen());
          }
          .width('100%')
          .padding({ left: 10, right: 10, top: 10, bottom: 10 })
          .alignItems(VerticalAlign.Center)
          .linearGradient({
            direction: GradientDirection.Top,
            colors: [['#B3000000', 0.0], ['#00000000', 1.0]]
          });
        }
        .width('100%')
        .height('100%');
      }

      if (this.fullscreen && this.showControls) {
        Text(this.screenLocked ? '🔒' : '🔓')
          .fontSize(16)
          .width(38)
          .height(38)
          .textAlign(TextAlign.Center)
          .borderRadius(RADIUS.pill)
          .backgroundColor('#800C0D10')
          .position({ x: 16, y: '44%' })
          .onClick(() => this.onToggleLock());
      }

      if (this.toastHint) {
        Text(this.toastHint)
          .fontSize(12)
          .fontColor('#FFFFFF')
          .textAlign(TextAlign.Center)
          .maxLines(2)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .constraintSize({ maxWidth: '84%' })
          .padding({ left: 14, right: 14, top: 7, bottom: 7 })
          .borderRadius(RADIUS.pill)
          .backgroundColor('#CC16181E')
          .hitTestBehavior(HitTestMode.None)
          .position({ x: '50%', y: 54 })
          .translate({ x: '-50%' });
      }
    }
    .width('100%')
    .height('100%');
  }
}
