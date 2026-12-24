import { accessibility } from '@kit.AccessibilityKit';
import { deviceInfo } from '@kit.BasicServicesKit';
import { HomeVideo } from '../common/network/HomeCatalog';
import { paletteFor, RADIUS, SPACE, ThemePalette } from '../common/theme/CapsuleTheme';

const HERO_AUTO_ADVANCE_MS: number = 5000;
const HERO_ACTIVE_DOT_WIDTH: number = 22;
const HERO_INACTIVE_DOT_SIZE: number = 6;

@Component
export struct HeroSpotlightCard {
  @Prop darkMode: boolean = true;
  @Prop sectionName: string = '';
  @Prop @Watch('onItemsChanged') items: HomeVideo[] = [];
  @State activeIndex: number = 0;
  @State indicatorProgress: number = 0;
  private lastFirstKey: string = '';
  private autoTimerId: number = -1;
  private inViewport: boolean = true;
  private reduceMotion: boolean = false;
  private isTouching: boolean = false;
  onSelect: (mediaKey: string) => void = () => {};

  private readonly onReduceMotionChanged = (enabled: boolean): void => {
    this.reduceMotion = enabled;
    this.restartAutoCycle();
  };

  aboutToAppear(): void {
    // 普通应用从 API 23 起可读取并监听减弱动态效果。
    if (deviceInfo.sdkApiVersion >= 23) {
      this.reduceMotion = accessibility.isAnimationReduceEnabledSync();
      accessibility.onAnimationReduceStateChange(this.onReduceMotionChanged);
    }
    this.restartAutoCycle();
  }

  aboutToDisappear(): void {
    if (deviceInfo.sdkApiVersion >= 23) {
      accessibility.offAnimationReduceStateChange(this.onReduceMotionChanged);
    }
    this.stopAutoCycle();
  }

  private theme(): ThemePalette {
    return paletteFor(this.darkMode);
  }

  private visibleItems(): HomeVideo[] {
    return this.items.slice(0, 5);
  }

  private onItemsChanged(): void {
    const list = this.visibleItems();
    const firstKey = list.length > 0 ? list[0].mediaKey : '';
    if (list.length === 0 || firstKey !== this.lastFirstKey || this.activeIndex >= list.length) {
      this.activeIndex = 0;
    }
    this.lastFirstKey = firstKey;
    this.restartAutoCycle();
  }

  private safeIndex(): number {
    const len = this.visibleItems().length;
    return len > 0 && this.activeIndex >= 0 && this.activeIndex < len ? this.activeIndex : 0;
  }

  private currentVideo(): HomeVideo | undefined {
    const list = this.visibleItems();
    return list.length > 0 ? list[this.safeIndex()] : undefined;
  }

  private videoAt(offset: number): HomeVideo | undefined {
    const list = this.visibleItems();
    if (list.length === 0) {
      return undefined;
    }
    const len = list.length;
    const idx = ((this.safeIndex() + offset) % len + len) % len;
    return list[idx];
  }

  private badgeText(): string {
    return this.currentVideo()?.updateStatus || this.sectionName || '精选';
  }

  private subtitleText(): string {
    const badge = this.badgeText();
    return this.sectionName && this.sectionName !== badge ? this.sectionName : '';
  }

  private auraColor(): string {
    const palette = ['#38FF7A1A', '#383B82F6', '#388B5CF6', '#3810B981', '#38F59E0B'];
    return palette[this.safeIndex() % palette.length];
  }

  private activeTrackColor(): string {
    return this.darkMode ? '#479CA3AF' : '#476B7280';
  }

  private inactiveDotColor(): string {
    return this.darkMode ? '#549CA3AF' : '#546B7280';
  }

  private canAutoCycle(): boolean {
    return !this.reduceMotion && this.visibleItems().length > 1 && this.inViewport && !this.isTouching;
  }

  private stopAutoCycle(): void {
    if (this.autoTimerId !== -1) {
      clearTimeout(this.autoTimerId);
      this.autoTimerId = -1;
    }
    this.indicatorProgress = this.reduceMotion || this.visibleItems().length <= 1 ? 1 : 0;
  }

  private restartAutoCycle(): void {
    this.stopAutoCycle();
    if (!this.canAutoCycle()) {
      return;
    }
    animateTo({ duration: HERO_AUTO_ADVANCE_MS, curve: Curve.Linear }, () => {
      this.indicatorProgress = 1;
    });
    this.autoTimerId = setTimeout(() => {
      this.autoTimerId = -1;
      if (this.canAutoCycle()) {
        this.stepPage(1);
      }
    }, HERO_AUTO_ADVANCE_MS);
  }

  private onViewportChanged(visible: boolean): void {
    if (this.inViewport === visible) {
      return;
    }
    this.inViewport = visible;
    if (visible) {
      this.restartAutoCycle();
    } else {
      this.stopAutoCycle();
    }
  }

  private handleTouchType(type: TouchType): void {
    if (type === TouchType.Down) {
      this.isTouching = true;
      this.stopAutoCycle();
    } else if (type === TouchType.Up || type === TouchType.Cancel) {
      this.isTouching = false;
      this.restartAutoCycle();
    }
  }

  private selectIndex(index: number): void {
    const len = this.visibleItems().length;
    if (len <= 0) {
      return;
    }
    this.activeIndex = ((index % len) + len) % len;
    this.restartAutoCycle();
  }

  private stepPage(delta: number): void {
    const list = this.visibleItems();
    if (list.length <= 1) {
      return;
    }
    const len = list.length;
    this.activeIndex = ((this.safeIndex() + delta) % len + len) % len;
    this.restartAutoCycle();
  }

  build() {
    if (this.visibleItems().length > 0) {
      Column({ space: SPACE.sm }) {
        Stack({ alignContent: Alignment.Center }) {
          if (this.visibleItems().length > 1 && this.videoAt(-1)?.coverUrl) {
            Image(this.videoAt(-1)!.coverUrl)
              .width('78%')
              .constraintSize({ minWidth: 236, maxWidth: 460 })
              .height(200)
              .objectFit(ImageFit.Cover)
              .borderRadius(20)
              .border({ width: 1, color: '#29FFFFFF' })
              .opacity(0.72)
              .scale({ x: 0.84, y: 0.84 })
              .rotate({ y: 1, angle: 20 })
              .translate({ x: -54, y: 3 })
              .animation({ duration: 420, curve: Curve.EaseOut })
              .onClick(() => this.stepPage(-1));
          }

          if (this.visibleItems().length > 1 && this.videoAt(1)?.coverUrl) {
            Image(this.videoAt(1)!.coverUrl)
              .width('78%')
              .constraintSize({ minWidth: 236, maxWidth: 460 })
              .height(200)
              .objectFit(ImageFit.Cover)
              .borderRadius(20)
              .border({ width: 1, color: '#29FFFFFF' })
              .opacity(0.72)
              .scale({ x: 0.84, y: 0.84 })
              .rotate({ y: 1, angle: -20 })
              .translate({ x: 54, y: 3 })
              .animation({ duration: 420, curve: Curve.EaseOut })
              .onClick(() => this.stepPage(1));
          }

          Stack({ alignContent: Alignment.BottomStart }) {
            if (this.currentVideo()?.coverUrl) {
              Image(this.currentVideo()!.coverUrl)
                .width('100%')
                .height(200)
                .objectFit(ImageFit.Cover)
                .backgroundColor(this.theme().surface2);
            } else {
              Row()
                .width('100%')
                .height(200)
                .backgroundColor(this.theme().surface2);
            }

            Column()
              .width('100%')
              .height(200)
              .linearGradient({
                direction: GradientDirection.Bottom,
                colors: [
                  ['#38000000', 0.0],
                  ['#00000000', 0.28],
                  ['#66000000', 0.56],
                  ['#E6000000', 1.0]
                ]
              });

            Row() {
              Text(this.badgeText())
                .fontSize(10)
                .fontWeight(FontWeight.Bold)
                .fontColor('#FFFFFF')
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .constraintSize({ maxWidth: 140 })
                .padding({ left: 8, right: 8, top: 3, bottom: 3 })
                .borderRadius(RADIUS.pill)
                .backgroundColor(this.theme().accent);
            }
            .width('100%')
            .padding({ left: 13, right: 13, top: 11 })
            .position({ x: 0, y: 0 });

            Column({ space: 2 }) {
              Text(this.currentVideo()?.title || '精选推荐')
                .fontSize(17)
                .fontWeight(FontWeight.Bold)
                .fontColor('#FFFFFF')
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .textShadow({ radius: 6, color: '#73000000', offsetX: 0, offsetY: 2 });

              if (this.subtitleText().length > 0) {
                Text(this.subtitleText())
                  .fontSize(11.5)
                  .fontColor('#D1FFFFFF')
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis });
              }
            }
            .width('100%')
            .alignItems(HorizontalAlign.Start)
            .padding({ left: 13, right: 13, bottom: 12 });
          }
          .width('78%')
          .constraintSize({ minWidth: 236, maxWidth: 460 })
          .height(200)
          .borderRadius(20)
          .border({ width: 1, color: '#29FFFFFF' })
          .clip(true)
          .shadow({ radius: 26, color: '#59000000', offsetX: 0, offsetY: 12 })
          .animation({ duration: 420, curve: Curve.EaseOut })
          .onClick(() => {
            const current = this.currentVideo();
            if (current) {
              this.onSelect(current.mediaKey);
            }
          });
        }
        .width('100%')
        .height(212)
        .clip(false);

        Row({ space: 5 }) {
          ForEach(this.visibleItems(), (item: HomeVideo, index: number) => {
            Stack({ alignContent: Alignment.Start }) {
              if (this.safeIndex() === index) {
                Row()
                  .width(HERO_ACTIVE_DOT_WIDTH)
                  .height(HERO_INACTIVE_DOT_SIZE)
                  .borderRadius(RADIUS.pill)
                  .backgroundColor(this.theme().accent)
                  .translate({ x: (this.indicatorProgress - 1) * HERO_ACTIVE_DOT_WIDTH });
              }
            }
            .width(this.safeIndex() === index ? HERO_ACTIVE_DOT_WIDTH : HERO_INACTIVE_DOT_SIZE)
            .height(HERO_INACTIVE_DOT_SIZE)
            .borderRadius(RADIUS.pill)
            .clip(true)
            .backgroundColor(this.safeIndex() === index ? this.activeTrackColor() : this.inactiveDotColor())
            .animation({ duration: 240, curve: Curve.EaseOut })
            .onClick(() => this.selectIndex(index));
          }, (item: HomeVideo) => item.mediaKey);
        }
        .width('100%')
        .justifyContent(FlexAlign.Center);
      }
      .width('100%')
      .padding({ top: 8, bottom: 8 })
      .clip(false)
      .radialGradient({
        center: ['50%', '44%'],
        radius: '68%',
        colors: [[this.auraColor(), 0.0], ['#00000000', 1.0]]
      })
      .onTouch((event: TouchEvent) => this.handleTouchType(event.type))
      .onVisibleAreaChange([0.0], (isVisible: boolean) => this.onViewportChanged(isVisible))
      .gesture(
        PanGesture({ direction: PanDirection.Horizontal, distance: 12 })
          .onActionEnd((event: GestureEvent) => {
            if (Math.abs(event.offsetX) >= 24) {
              this.stepPage(event.offsetX < 0 ? 1 : -1);
            }
          })
      )
      .animation({ duration: 450, curve: Curve.EaseOut });
    }
  }
}

@Component
export struct HeroSpotlightSkeleton {
  @Prop darkMode: boolean = true;
  private dots: number[] = [0, 1, 2, 3, 4];

  private theme(): ThemePalette {
    return paletteFor(this.darkMode);
  }

  build() {
    Column({ space: SPACE.sm }) {
      Stack({ alignContent: Alignment.Center }) {
        Row()
          .width('78%')
          .constraintSize({ minWidth: 236, maxWidth: 460 })
          .height(200)
          .borderRadius(20)
          .backgroundColor(this.theme().skeletonBase)
          .border({ width: 1, color: this.theme().outline })
          .opacity(0.45)
          .scale({ x: 0.84, y: 0.84 })
          .rotate({ y: 1, angle: 20 })
          .translate({ x: -54, y: 3 });

        Row()
          .width('78%')
          .constraintSize({ minWidth: 236, maxWidth: 460 })
          .height(200)
          .borderRadius(20)
          .backgroundColor(this.theme().skeletonBase)
          .border({ width: 1, color: this.theme().outline })
          .opacity(0.45)
          .scale({ x: 0.84, y: 0.84 })
          .rotate({ y: 1, angle: -20 })
          .translate({ x: 54, y: 3 });

        Column() {
          Row() {
            Row()
              .width(52)
              .height(18)
              .borderRadius(RADIUS.pill)
              .backgroundColor(this.theme().skeletonHighlight);
            Blank();
            Row()
              .width(44)
              .height(18)
              .borderRadius(RADIUS.pill)
              .backgroundColor(this.theme().skeletonHighlight);
          }
          .width('100%')
          .padding({ left: 13, right: 13, top: 11 });

          Blank();

          Column({ space: 6 }) {
            Row()
              .width(148)
              .height(17)
              .borderRadius(6)
              .backgroundColor(this.theme().skeletonHighlight);
            Row()
              .width(96)
              .height(12)
              .borderRadius(5)
              .backgroundColor(this.theme().skeletonHighlight)
              .opacity(0.8);
          }
          .width('100%')
          .alignItems(HorizontalAlign.Start)
          .padding({ left: 13, right: 13, bottom: 12 });
        }
        .width('78%')
        .constraintSize({ minWidth: 236, maxWidth: 460 })
        .height(200)
        .borderRadius(20)
        .backgroundColor(this.theme().skeletonBase)
        .border({ width: 1, color: this.theme().outline });
      }
      .width('100%')
      .height(212)
      .clip(false);

      Row({ space: 5 }) {
        ForEach(this.dots, (idx: number) => {
          Row()
            .width(idx === 0 ? HERO_ACTIVE_DOT_WIDTH : HERO_INACTIVE_DOT_SIZE)
            .height(HERO_INACTIVE_DOT_SIZE)
            .borderRadius(RADIUS.pill)
            .backgroundColor(idx === 0 ? this.theme().skeletonHighlight : this.theme().skeletonBase);
        }, (idx: number) => 'sk_dot_' + String(idx));
      }
      .width('100%')
      .justifyContent(FlexAlign.Center);
    }
    .width('100%')
    .padding({ top: 8, bottom: 8 })
    .clip(false);
  }
}
