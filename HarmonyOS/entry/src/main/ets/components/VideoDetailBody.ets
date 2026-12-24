import { RelatedVideoItem } from '../common/network/AnimeRelatedCatalog';
import { CatalogDetail, CatalogEpisode } from '../common/network/VideoCatalog';
import { isAnimeVideo, paletteFor, RADIUS, SPACE, ThemePalette } from '../common/theme/CapsuleTheme';
import { RelatedVideoSections } from './RelatedVideoSections';

@Component
export struct VideoDetailBody {
  @Prop darkMode: boolean = true;
  @Prop detail: CatalogDetail = { mediaKey: '', title: '视频详情', description: '', coverUrl: '', videoType: 0, episodes: [] };
  @Prop orderedEpisodes: CatalogEpisode[] = [];
  @Prop selectedKey: string = '';
  @Prop currentEpisodeTitle: string = '';
  @Prop message: string = '';
  @Prop loading: boolean = false;
  @Prop favorite: boolean = false;
  @Prop savingFavorite: boolean = false;
  @Prop audioOnlyMode: boolean = false;
  @Prop activeResolution: string = '1080P';
  @Prop seriesItems: RelatedVideoItem[] = [];
  @Prop recommendations: RelatedVideoItem[] = [];
  @State descExpanded: boolean = false;
  bodyScroller: Scroller = new Scroller();
  private episodeScroller: Scroller = new Scroller();
  onRetryDetail: () => void = () => {};
  onToggleFavorite: () => void = () => {};
  onToggleAudioOnly: () => void = () => {};
  onShare: () => void = () => {};
  onOpenDownload: () => void = () => {};
  onOpenResolution: () => void = () => {};
  onOpenAllEpisodes: () => void = () => {};
  onSelectEpisode: (episode: CatalogEpisode) => void = () => {};
  onSelectRelatedVideo: (mediaKey: string) => void = () => {};

  private theme(): ThemePalette {
    return paletteFor(this.darkMode);
  }

  build() {
    Scroll(this.bodyScroller) {
      Column({ space: SPACE.section }) {
        Column({ space: SPACE.xs }) {
          Text(this.detail.title || '视频详情')
            .fontSize(20)
            .fontWeight(FontWeight.Bold)
            .fontColor(this.theme().textPrimary)
            .maxLines(2)
            .textOverflow({ overflow: TextOverflow.Ellipsis });

          Row({ space: SPACE.sm }) {
            if (this.detail.episodes.length > 0) {
              Text('共 ' + String(this.detail.episodes.length) + ' 集')
                .fontSize(12)
                .fontColor(this.theme().textSecondary);
            }
            if (this.currentEpisodeTitle) {
              Text('正在播放：' + this.currentEpisodeTitle)
                .fontSize(12)
                .fontColor(this.theme().accentText)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis });
            }
          }
          .width('100%');
        }
        .width('100%')
        .alignItems(HorizontalAlign.Start);

        if (this.message) {
          Row({ space: SPACE.sm }) {
            Text(this.message)
              .fontSize(13)
              .fontColor(this.theme().accentText)
              .layoutWeight(1);
            if (this.message.startsWith('详情加载失败')) {
              Text('重试')
                .fontSize(12)
                .fontWeight(FontWeight.Bold)
                .fontColor('#FFFFFF')
                .padding({ left: 12, right: 12, top: 6, bottom: 6 })
                .borderRadius(RADIUS.pill)
                .backgroundColor(this.theme().accent)
                .onClick(() => {
                  if (!this.loading) {
                    this.onRetryDetail();
                  }
                });
            }
          }
          .width('100%')
          .padding(SPACE.cardPad)
          .borderRadius(RADIUS.md)
          .backgroundColor(this.theme().accentSoft)
          .border({ width: 1, color: this.theme().accent });
        }

        if (this.detail.mediaKey) {
          Row({ space: SPACE.sm }) {
            Row({ space: 4 }) {
              Text(this.favorite ? '★' : '☆')
                .fontSize(14)
                .fontColor(this.favorite ? this.theme().accentText : this.theme().textPrimary);
              Text(this.favorite ? '已收藏' : '收藏')
                .fontSize(12)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.favorite ? this.theme().accentText : this.theme().textPrimary);
            }
            .layoutWeight(1)
            .height(40)
            .justifyContent(FlexAlign.Center)
            .borderRadius(RADIUS.pill)
            .backgroundColor(this.favorite ? this.theme().accentSoft : this.theme().surface)
            .border({ width: 1, color: this.favorite ? this.theme().accent : this.theme().outline })
            .enabled(!this.savingFavorite)
            .onClick(() => this.onToggleFavorite());

            Row({ space: 4 }) {
              Text('♪')
                .fontSize(14)
                .fontColor(this.audioOnlyMode ? this.theme().accentText : this.theme().textPrimary);
              Text('听视频')
                .fontSize(12)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.audioOnlyMode ? this.theme().accentText : this.theme().textPrimary);
            }
            .layoutWeight(1)
            .height(40)
            .justifyContent(FlexAlign.Center)
            .borderRadius(RADIUS.pill)
            .backgroundColor(this.audioOnlyMode ? this.theme().accentSoft : this.theme().surface)
            .border({ width: 1, color: this.audioOnlyMode ? this.theme().accent : this.theme().outline })
            .onClick(() => this.onToggleAudioOnly());

            Row({ space: 4 }) {
              Text('↗')
                .fontSize(14)
                .fontColor(this.theme().textPrimary);
              Text('分享')
                .fontSize(12)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.theme().textPrimary);
            }
            .layoutWeight(1)
            .height(40)
            .justifyContent(FlexAlign.Center)
            .borderRadius(RADIUS.pill)
            .backgroundColor(this.theme().surface)
            .border({ width: 1, color: this.theme().outline })
            .onClick(() => this.onShare());

            Row({ space: 4 }) {
              Text('↓')
                .fontSize(14)
                .fontWeight(FontWeight.Bold)
                .fontColor('#FFFFFF');
              Text('下载')
                .fontSize(12)
                .fontWeight(FontWeight.Bold)
                .fontColor('#FFFFFF');
            }
            .layoutWeight(1)
            .height(40)
            .justifyContent(FlexAlign.Center)
            .borderRadius(RADIUS.pill)
            .backgroundColor(this.theme().accent)
            .onClick(() => this.onOpenDownload());
          }
          .width('100%');
        }

        if (isAnimeVideo(this.detail.videoType, this.detail.title)) {
          Row({ space: SPACE.sm }) {
            Text('番剧源')
              .fontSize(11)
              .fontWeight(FontWeight.Bold)
              .fontColor('#FFFFFF')
              .padding({ left: 8, right: 8, top: 3, bottom: 3 })
              .borderRadius(RADIUS.pill)
              .backgroundColor(this.theme().accent);
            Text('当前线路已自动优选 · ' + this.activeResolution)
              .fontSize(12)
              .fontColor(this.theme().accentText)
              .layoutWeight(1)
              .maxLines(1);
            Text('设置 ›')
              .fontSize(12)
              .fontColor(this.theme().accentText);
          }
          .width('100%')
          .padding(SPACE.cardPad)
          .borderRadius(RADIUS.md)
          .backgroundColor(this.theme().accentSoft)
          .border({ width: 1, color: this.theme().outline })
          .onClick(() => this.onOpenResolution());
        }

        if (this.orderedEpisodes.length > 0) {
          Column({ space: SPACE.sm }) {
            Row() {
              Text('选集')
                .fontSize(17)
                .fontWeight(FontWeight.Bold)
                .fontColor(this.theme().textPrimary);
              Blank();
              Text('全部 ' + String(this.detail.episodes.length) + ' 集 ›')
                .fontSize(12)
                .fontColor(this.theme().accentText)
                .onClick(() => this.onOpenAllEpisodes());
            }
            .width('100%');

            Stack({ alignContent: Alignment.End }) {
              Scroll(this.episodeScroller) {
                Row({ space: SPACE.sm }) {
                  ForEach(this.orderedEpisodes, (episode: CatalogEpisode) => {
                    Text(episode.title)
                      .fontSize(13)
                      .fontWeight(this.selectedKey === episode.episodeKey ? FontWeight.Bold : FontWeight.Medium)
                      .fontColor(this.selectedKey === episode.episodeKey ? this.theme().accentText : this.theme().textPrimary)
                      .padding({ left: 14, right: 14, top: 10, bottom: 10 })
                      .constraintSize({ minWidth: 64, minHeight: 42 })
                      .textAlign(TextAlign.Center)
                      .borderRadius(RADIUS.md)
                      .backgroundColor(this.selectedKey === episode.episodeKey ? this.theme().accentSoft : this.theme().surface)
                      .border({
                        width: 1,
                        color: this.selectedKey === episode.episodeKey ? this.theme().accent : this.theme().outline
                      })
                      .onClick(() => this.onSelectEpisode(episode));
                  }, (episode: CatalogEpisode) => episode.episodeKey);
                }
                .padding({ right: 20 });
              }
              .scrollable(ScrollDirection.Horizontal)
              .scrollBar(BarState.Off)
              .width('100%');

              Row()
                .width(24)
                .height(44)
                .linearGradient({
                  direction: GradientDirection.Left,
                  colors: [[this.theme().pageBg, 0.0], [this.theme().pageBgTransparent, 1.0]]
                })
                .hitTestBehavior(HitTestMode.None);
            }
            .width('100%');
          }
          .width('100%');
        }

        Column({ space: SPACE.sm }) {
          Row() {
            Text('剧情简介')
              .fontSize(15)
              .fontWeight(FontWeight.Bold)
              .fontColor(this.theme().textPrimary);
            Blank();
            Text(this.descExpanded ? '收起' : '展开')
              .fontSize(12)
              .fontColor(this.theme().accentText);
          }
          .width('100%');

          Text(this.detail.description || '暂无简介')
            .fontSize(13)
            .lineHeight(20)
            .fontColor(this.theme().textSecondary)
            .maxLines(this.descExpanded ? 20 : 3)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%');
        }
        .width('100%')
        .padding(SPACE.cardPad)
        .borderRadius(RADIUS.lg)
        .backgroundColor(this.theme().surface)
        .border({ width: 1, color: this.theme().outline })
        .onClick(() => {
          this.descExpanded = !this.descExpanded;
        });

        if (this.seriesItems.length > 0 || this.recommendations.length > 0) {
          RelatedVideoSections({
            darkMode: this.darkMode,
            seriesItems: this.seriesItems,
            recommendations: this.recommendations,
            onSelectVideo: (mediaKey: string) => this.onSelectRelatedVideo(mediaKey)
          });
        }
      }
      .width('100%')
      .padding({ left: SPACE.pageX, right: SPACE.pageX, top: SPACE.section, bottom: 32 });
    }
    .layoutWeight(1)
    .width('100%')
    .scrollBar(BarState.Off);
  }
}
