import { PersonalRecord } from '../common/storage/RecordPolicy';
import { paletteFor, progressRatio, RADIUS, SPACE, ThemePalette } from '../common/theme/CapsuleTheme';

@Component
export struct MineProfilePanel {
  @Prop darkMode: boolean = true;
  @Prop favorites: PersonalRecord[] = [];
  @Prop history: PersonalRecord[] = [];
  onOpenVideo: (mediaKey: string) => void = () => {};
  onToggleTheme: () => void = () => {};
  onJumpHot: () => void = () => {};

  private theme(): ThemePalette {
    return paletteFor(this.darkMode);
  }

  private heroCover(): string {
    if (this.history.length > 0 && this.history[0].coverUrl) {
      return this.history[0].coverUrl;
    }
    if (this.favorites.length > 0 && this.favorites[0].coverUrl) {
      return this.favorites[0].coverUrl;
    }
    return '';
  }

  build() {
    Column({ space: SPACE.section }) {
      // 22vp 剧照画框
      Stack({ alignContent: Alignment.BottomStart }) {
        if (this.heroCover()) {
          Image(this.heroCover())
            .width('100%')
            .height(156)
            .objectFit(ImageFit.Cover)
            .borderRadius(RADIUS.xl);
        } else {
          Row()
            .width('100%')
            .height(156)
            .borderRadius(RADIUS.xl)
            .linearGradient({
              angle: 135,
              colors: [[this.theme().accentSoft, 0.0], [this.theme().surface, 1.0]]
            });
        }

        Column()
          .width('100%')
          .height(92)
          .linearGradient({
            direction: GradientDirection.Bottom,
            colors: [['#000C0D10', 0.0], ['#CC0C0D10', 1.0]]
          });

        Column({ space: 4 }) {
          Text('影幕 · 私人片库')
            .fontSize(17)
            .fontWeight(FontWeight.Bold)
            .fontColor('#FFFFFF');
          Text(this.history.length > 0 ? ('最近观看：' + this.history[0].title) : '开始观看你的第一部影片')
            .fontSize(12)
            .fontColor('#E5E7EB')
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis });
        }
        .alignItems(HorizontalAlign.Start)
        .padding(SPACE.section);
      }
      .width('100%')
      .borderRadius(RADIUS.xl)
      .clip(true)
      .border({ width: 1, color: this.theme().outline });

      // 2x2 功能宫格（18vp 浮岛）
      Column({ space: SPACE.md }) {
        Row({ space: SPACE.md }) {
          this.metricTile('观看历史', String(this.history.length) + ' 条记录', '◷');
          this.metricTile('我的收藏', String(this.favorites.length) + ' 部影片', '★');
        }.width('100%');

        Row({ space: SPACE.md }) {
          Column({ space: 6 }) {
            Text('✦')
              .fontSize(16)
              .fontColor(this.theme().accentText)
              .width(34)
              .height(34)
              .textAlign(TextAlign.Center)
              .borderRadius(RADIUS.sm)
              .backgroundColor(this.theme().accentSoft);
            Text('热门榜单')
              .fontSize(14)
              .fontWeight(FontWeight.Bold)
              .fontColor(this.theme().textPrimary);
            Text('直达热播精选')
              .fontSize(12)
              .fontColor(this.theme().textSecondary);
          }
          .layoutWeight(1)
          .alignItems(HorizontalAlign.Start)
          .padding(SPACE.cardPad)
          .borderRadius(RADIUS.lg)
          .backgroundColor(this.theme().surface)
          .border({ width: 1, color: this.theme().outline })
          .onClick(() => this.onJumpHot());

          Column({ space: 6 }) {
            Text(this.darkMode ? '☾' : '☀')
              .fontSize(16)
              .fontColor(this.theme().accentText)
              .width(34)
              .height(34)
              .textAlign(TextAlign.Center)
              .borderRadius(RADIUS.sm)
              .backgroundColor(this.theme().accentSoft);
            Text('界面外观')
              .fontSize(14)
              .fontWeight(FontWeight.Bold)
              .fontColor(this.theme().textPrimary);
            Text(this.darkMode ? '深色炭黑模式' : '浅色暖灰模式')
              .fontSize(12)
              .fontColor(this.theme().textSecondary);
          }
          .layoutWeight(1)
          .alignItems(HorizontalAlign.Start)
          .padding(SPACE.cardPad)
          .borderRadius(RADIUS.lg)
          .backgroundColor(this.theme().surface)
          .border({ width: 1, color: this.theme().outline })
          .onClick(() => this.onToggleTheme());
        }.width('100%');
      }.width('100%');

      Column({ space: SPACE.sm }) {
        Text('我的收藏')
          .fontSize(17)
          .fontWeight(FontWeight.Bold)
          .fontColor(this.theme().textPrimary)
          .width('100%');

        if (this.favorites.length === 0) {
          Text('暂无收藏')
            .fontSize(13)
            .fontColor(this.theme().textSecondary)
            .padding(SPACE.section)
            .width('100%')
            .textAlign(TextAlign.Center)
            .borderRadius(RADIUS.lg)
            .backgroundColor(this.theme().surface)
            .border({ width: 1, color: this.theme().outline });
        } else {
          ForEach(this.favorites, (record: PersonalRecord) => {
            this.recordRow(record, '已收藏');
          }, (record: PersonalRecord) => 'fav_' + record.mediaKey);
        }
      }.width('100%');

      Column({ space: SPACE.sm }) {
        Text('观看记录')
          .fontSize(17)
          .fontWeight(FontWeight.Bold)
          .fontColor(this.theme().textPrimary)
          .width('100%');

        if (this.history.length === 0) {
          Text('暂无观看记录')
            .fontSize(13)
            .fontColor(this.theme().textSecondary)
            .padding(SPACE.section)
            .width('100%')
            .textAlign(TextAlign.Center)
            .borderRadius(RADIUS.lg)
            .backgroundColor(this.theme().surface)
            .border({ width: 1, color: this.theme().outline });
        } else {
          ForEach(this.history, (record: PersonalRecord) => {
            this.recordRow(record, '已看 ' + String(Math.floor(record.position / 60)) + ' 分');
          }, (record: PersonalRecord) => 'hist_' + record.mediaKey);
        }
      }.width('100%');
    }
    .width('100%');
  }

  @Builder
  private metricTile(title: string, sub: string, icon: string) {
    Column({ space: 6 }) {
      Text(icon)
        .fontSize(16)
        .fontColor(this.theme().accentText)
        .width(34)
        .height(34)
        .textAlign(TextAlign.Center)
        .borderRadius(RADIUS.sm)
        .backgroundColor(this.theme().accentSoft);
      Text(title)
        .fontSize(14)
        .fontWeight(FontWeight.Bold)
        .fontColor(this.theme().textPrimary);
      Text(sub)
        .fontSize(12)
        .fontColor(this.theme().textSecondary);
    }
    .layoutWeight(1)
    .alignItems(HorizontalAlign.Start)
    .padding(SPACE.cardPad)
    .borderRadius(RADIUS.lg)
    .backgroundColor(this.theme().surface)
    .border({ width: 1, color: this.theme().outline });
  }

  @Builder
  private recordRow(record: PersonalRecord, meta: string) {
    Row({ space: SPACE.md }) {
      if (record.coverUrl) {
        Image(record.coverUrl)
          .width(52)
          .height(68)
          .objectFit(ImageFit.Cover)
          .borderRadius(RADIUS.sm)
          .backgroundColor(this.theme().surface2);
      } else {
        Column() {
          Text('▶')
            .fontSize(14)
            .fontColor(this.theme().accentText);
        }
        .width(52)
        .height(68)
        .justifyContent(FlexAlign.Center)
        .borderRadius(RADIUS.sm)
        .backgroundColor(this.theme().accentSoft);
      }

      Column({ space: 6 }) {
        Text(record.title || '未命名视频')
          .fontSize(15)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.theme().textPrimary)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis });

        Text(meta)
          .fontSize(12)
          .fontColor(this.theme().textSecondary);

        if (record.duration > 0) {
          Stack({ alignContent: Alignment.Start }) {
            Row()
              .width('100%')
              .height(3)
              .borderRadius(RADIUS.pill)
              .backgroundColor(this.theme().surface2);
            Row()
              .width(String(Math.max(8, Math.round(progressRatio(record.position, record.duration) * 100))) + '%')
              .height(3)
              .borderRadius(RADIUS.pill)
              .backgroundColor(this.theme().accent);
          }
          .width('100%')
          .height(3);
        }
      }
      .alignItems(HorizontalAlign.Start)
      .layoutWeight(1);

      Text('›')
        .fontSize(20)
        .fontColor(this.theme().textSecondary);
    }
    .width('100%')
    .padding(SPACE.cardPad)
    .borderRadius(RADIUS.lg)
    .backgroundColor(this.theme().surface)
    .border({ width: 1, color: this.theme().outline })
    .onClick(() => this.onOpenVideo(record.mediaKey));
  }
}
