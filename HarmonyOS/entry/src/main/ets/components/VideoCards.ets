import { HomeVideo } from '../common/network/HomeCatalog';
import { PersonalRecord } from '../common/storage/RecordPolicy';
import { paletteFor, progressRatio, RADIUS, SPACE, ThemePalette } from '../common/theme/CapsuleTheme';

@Component
export struct PosterVideoCard {
  @Prop darkMode: boolean = true;
  @Prop video: HomeVideo = { mediaKey: '', title: '', coverUrl: '', updateStatus: '' };
  @Prop badgeText: string = '';
  @Prop rankIndex: number = 0;
  onSelect: (mediaKey: string) => void = () => {};

  private theme(): ThemePalette {
    return paletteFor(this.darkMode);
  }

  build() {
    Column({ space: SPACE.xs }) {
      Stack({ alignContent: Alignment.BottomStart }) {
        if (this.video.coverUrl) {
          Image(this.video.coverUrl)
            .width('100%')
            .aspectRatio(2 / 3)
            .objectFit(ImageFit.Cover)
            .borderRadius(RADIUS.md)
            .backgroundColor(this.theme().surface2);
        } else {
          Column() {
            Text(this.video.title.slice(0, 1) || '影')
              .fontSize(24)
              .fontWeight(FontWeight.Bold)
              .fontColor(this.theme().textSecondary);
          }
          .width('100%')
          .aspectRatio(2 / 3)
          .justifyContent(FlexAlign.Center)
          .alignItems(HorizontalAlign.Center)
          .borderRadius(RADIUS.md)
          .backgroundColor(this.theme().surface2);
        }

        Row() {
          if (this.rankIndex > 0) {
            Text('TOP ' + String(this.rankIndex))
              .fontSize(10)
              .fontWeight(FontWeight.Bold)
              .fontColor('#FFFFFF')
              .padding({ left: 6, right: 6, top: 3, bottom: 3 })
              .borderRadius(6)
              .backgroundColor(this.rankIndex <= 3 ? this.theme().accent : this.theme().badgeBg);
          }
          Blank();
          if (this.badgeText) {
            Text(this.badgeText)
              .fontSize(10)
              .fontWeight(FontWeight.Bold)
              .fontColor('#FFB86C')
              .padding({ left: 6, right: 6, top: 3, bottom: 3 })
              .borderRadius(6)
              .backgroundColor(this.theme().badgeBg);
          }
        }
        .width('100%')
        .padding(6)
        .position({ x: 0, y: 0 });

        if (this.video.updateStatus) {
          Text(this.video.updateStatus)
            .fontSize(10)
            .fontWeight(FontWeight.Medium)
            .fontColor('#FFFFFF')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .padding({ left: 6, right: 6, top: 3, bottom: 3 })
            .borderRadius(6)
            .backgroundColor(this.theme().badgeBg)
            .margin(6);
        }
      }
      .width('100%')
      .borderRadius(RADIUS.md)
      .clip(true)
      .border({ width: 1, color: this.theme().outline });

      Text(this.video.title || '未命名视频')
        .fontSize(13)
        .fontWeight(FontWeight.Medium)
        .fontColor(this.theme().textPrimary)
        .maxLines(2)
        .lineHeight(18)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .width('100%');
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
    .onClick(() => this.onSelect(this.video.mediaKey));
  }
}

@Component
export struct ContinueWatchCard {
  @Prop darkMode: boolean = true;
  @Prop record: PersonalRecord = {
    mediaKey: '',
    title: '',
    coverUrl: '',
    episodeKey: '',
    position: 0,
    duration: 0,
    updatedAt: 0
  };
  onSelect: (mediaKey: string) => void = () => {};
  onRemove: (mediaKey: string) => void = () => {};

  private theme(): ThemePalette {
    return paletteFor(this.darkMode);
  }

  private percentText(): string {
    const minutes = Math.max(1, Math.floor(this.record.position / 60));
    return '已看 ' + String(minutes) + ' 分钟';
  }

  @Builder
  private peekContextMenu() {
    Column() {
      Row() {
        Text('继续播放')
          .fontSize(13.5)
          .fontWeight(FontWeight.Bold)
          .fontColor(this.theme().textPrimary)
          .layoutWeight(1);
        Text('▶')
          .fontSize(12)
          .fontColor(this.theme().textPrimary);
      }
      .width(172)
      .padding({ left: 12, right: 12, top: 11, bottom: 11 })
      .onClick(() => this.onSelect(this.record.mediaKey));

      Row()
        .width(160)
        .height(1)
        .backgroundColor(this.theme().outline);

      Row() {
        Text('删除记录')
          .fontSize(13.5)
          .fontWeight(FontWeight.Bold)
          .fontColor(this.theme().danger)
          .layoutWeight(1);
        Text('✕')
          .fontSize(12)
          .fontColor(this.theme().danger);
      }
      .width(172)
      .padding({ left: 12, right: 12, top: 11, bottom: 11 })
      .onClick(() => this.onRemove(this.record.mediaKey));
    }
    .padding(6)
    .borderRadius(16)
    .backgroundColor(this.theme().surface)
    .border({ width: 1, color: this.theme().outline });
  }

  build() {
    Row({ space: SPACE.md }) {
      Stack({ alignContent: Alignment.BottomStart }) {
        if (this.record.coverUrl) {
          Image(this.record.coverUrl)
            .width(56)
            .height(76)
            .objectFit(ImageFit.Cover)
            .borderRadius(RADIUS.sm)
            .backgroundColor(this.theme().surface2);
        } else {
          Column() {
            Text('▶')
              .fontSize(16)
              .fontColor(this.theme().accentText);
          }
          .width(56)
          .height(76)
          .justifyContent(FlexAlign.Center)
          .borderRadius(RADIUS.sm)
          .backgroundColor(this.theme().accentSoft);
        }
      }
      .borderRadius(RADIUS.sm)
      .clip(true);

      Column({ space: 6 }) {
        Text(this.record.title || '未命名视频')
          .fontSize(14)
          .fontWeight(FontWeight.Bold)
          .fontColor(this.theme().textPrimary)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%');

        Text(this.percentText())
          .fontSize(12)
          .fontColor(this.theme().textSecondary)
          .maxLines(1)
          .width('100%');

        Stack({ alignContent: Alignment.Start }) {
          Row()
            .width('100%')
            .height(4)
            .borderRadius(RADIUS.pill)
            .backgroundColor(this.theme().surface2);

          Row()
            .width(String(Math.max(12, Math.round(progressRatio(this.record.position, this.record.duration) * 100))) + '%')
            .height(4)
            .borderRadius(RADIUS.pill)
            .backgroundColor(this.theme().accent);
        }
        .width('100%')
        .height(4);
      }
      .layoutWeight(1)
      .alignItems(HorizontalAlign.Start);
    }
    .width(236)
    .padding(SPACE.cardPad)
    .borderRadius(RADIUS.lg)
    .backgroundColor(this.theme().surface)
    .border({ width: 1, color: this.theme().outline })
    .onClick(() => this.onSelect(this.record.mediaKey))
    .bindContextMenu(this.peekContextMenu, ResponseType.LongPress);
  }
}

@Component
export struct SkeletonCardGrid {
  @Prop darkMode: boolean = true;
  private placeholders: number[] = [1, 2, 3, 4, 5, 6];

  private theme(): ThemePalette {
    return paletteFor(this.darkMode);
  }

  build() {
    Grid() {
      ForEach(this.placeholders, (item: number) => {
        GridItem() {
          Column({ space: SPACE.sm }) {
            Row()
              .width('100%')
              .aspectRatio(2 / 3)
              .borderRadius(RADIUS.md)
              .backgroundColor(this.theme().skeletonBase);

            Row()
              .width('82%')
              .height(12)
              .borderRadius(6)
              .backgroundColor(this.theme().skeletonHighlight);

            Row()
              .width('56%')
              .height(10)
              .borderRadius(5)
              .backgroundColor(this.theme().skeletonBase);
          }
          .width('100%')
          .alignItems(HorizontalAlign.Start);
        }
      }, (item: number) => String(item));
    }
    .columnsTemplate('1fr 1fr 1fr')
    .columnsGap(SPACE.md)
    .rowsGap(SPACE.lg)
    .width('100%')
    .height(420);
  }
}
