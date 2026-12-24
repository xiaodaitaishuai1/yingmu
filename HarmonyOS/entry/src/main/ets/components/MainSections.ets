import { HomeVideo } from '../common/network/HomeCatalog';
import { paletteFor, RADIUS, SPACE, ThemePalette } from '../common/theme/CapsuleTheme';
import { PosterVideoCard } from './VideoCards';
export { HeroSpotlightCard, HeroSpotlightSkeleton } from './HeroSpotlight';

@Component
export struct SearchResultCard {
  @Prop darkMode: boolean = true;
  @Prop video: HomeVideo = { mediaKey: '', title: '', coverUrl: '', updateStatus: '' };
  onSelect: (mediaKey: string) => void = () => {};

  private theme(): ThemePalette {
    return paletteFor(this.darkMode);
  }

  build() {
    Row({ space: SPACE.md }) {
      if (this.video.coverUrl) {
        Image(this.video.coverUrl)
          .width(72)
          .height(104)
          .objectFit(ImageFit.Cover)
          .borderRadius(RADIUS.md)
          .backgroundColor(this.theme().surface2);
      } else {
        Column() {
          Text('影')
            .fontSize(20)
            .fontWeight(FontWeight.Bold)
            .fontColor(this.theme().textSecondary);
        }
        .width(72)
        .height(104)
        .justifyContent(FlexAlign.Center)
        .borderRadius(RADIUS.md)
        .backgroundColor(this.theme().surface2);
      }

      Column({ space: SPACE.xs }) {
        Text(this.video.title || '未命名视频')
          .fontSize(15)
          .fontWeight(FontWeight.Bold)
          .fontColor(this.theme().textPrimary)
          .maxLines(2)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%');

        if (this.video.updateStatus) {
          Text(this.video.updateStatus)
            .fontSize(12)
            .fontColor(this.theme().textSecondary)
            .maxLines(1);
        }

        Blank();

        Row() {
          Text('立即播放')
            .fontSize(12)
            .fontWeight(FontWeight.Bold)
            .fontColor('#FFFFFF')
            .padding({ left: 14, right: 14, top: 6, bottom: 6 })
            .borderRadius(RADIUS.pill)
            .backgroundColor(this.theme().accent);
        }
        .width('100%');
      }
      .layoutWeight(1)
      .height(104)
      .alignItems(HorizontalAlign.Start);
    }
    .width('100%')
    .padding(SPACE.cardPad)
    .borderRadius(RADIUS.lg)
    .backgroundColor(this.theme().surface)
    .border({ width: 1, color: this.theme().outline })
    .onClick(() => this.onSelect(this.video.mediaKey));
  }
}

@Component
export struct VideoPosterGrid {
  @Prop darkMode: boolean = true;
  @Prop videos: HomeVideo[] = [];
  @Prop showRank: boolean = false;
  onSelect: (mediaKey: string) => void = () => {};

  build() {
    Column({ space: SPACE.lg }) {
      ForEach(this.chunkRows(), (row: HomeVideo[], rowIndex: number) => {
        Row({ space: SPACE.md }) {
          ForEach(row, (video: HomeVideo, colIndex: number) => {
            Column() {
              PosterVideoCard({
                darkMode: this.darkMode,
                video: video,
                rankIndex: this.showRank ? rowIndex * 3 + colIndex + 1 : 0,
                onSelect: (key: string) => this.onSelect(key)
              });
            }
            .layoutWeight(1);
          }, (video: HomeVideo) => video.mediaKey);

          if (row.length < 3) {
            ForEach(this.fillerIndices(3 - row.length), (pad: number) => {
              Column().layoutWeight(1);
            }, (pad: number) => 'pad_' + String(rowIndex) + '_' + String(pad));
          }
        }
        .width('100%')
        .alignItems(VerticalAlign.Top);
      }, (row: HomeVideo[], idx: number) => 'row_' + String(idx) + '_' + (row[0]?.mediaKey || ''));
    }
    .width('100%');
  }

  private chunkRows(): HomeVideo[][] {
    const rows: HomeVideo[][] = [];
    for (let i = 0; i < this.videos.length; i += 3) {
      rows.push(this.videos.slice(i, i + 3));
    }
    return rows;
  }

  private fillerIndices(count: number): number[] {
    const items: number[] = [];
    for (let i = 0; i < count; i++) {
      items.push(i);
    }
    return items;
  }
}
