import { hilog } from '@kit.PerformanceAnalysisKit';
import { router } from '@kit.ArkUI';
import { HomeRepository } from '../common/network/HomeRepository';
import { HomeSection, HomeVideo, searchCatalog } from '../common/network/HomeCatalog';
import { PersonalStore } from '../common/storage/PersonalStore';
import { PersonalRecord } from '../common/storage/RecordPolicy';
import { paletteFor, RADIUS, SPACE, ThemePalette } from '../common/theme/CapsuleTheme';
import { CapsuleDock } from '../components/CapsuleDock';
import { ContinueWatchCard, SkeletonCardGrid } from '../components/VideoCards';
import { HeroSpotlightCard, HeroSpotlightSkeleton, SearchResultCard, VideoPosterGrid } from '../components/MainSections';
import { MineProfilePanel } from '../components/MineProfilePanel';

AppStorage.setOrCreate('darkMode', true);

@Entry
@Component
struct MainPage {
  @StorageLink('darkMode') darkMode: boolean = true;
  @State selectedTab: number = 0;
  @State selectedCategory: number = 0;
  @State showAllCategories: boolean = false;
  @State searchOpen: boolean = false;
  @State sections: HomeSection[] = [];
  @State status: string = '正在加载…';
  @State query: string = '';
  @State searchResults: HomeVideo[] = [];
  @State favorites: PersonalRecord[] = [];
  @State history: PersonalRecord[] = [];
  @State failedRemovals: string[] = [];
  @State showTopFade: boolean = false;
  @State showCatLeftFade: boolean = false;
  private repository: HomeRepository = new HomeRepository();
  private categoryScroller: Scroller = new Scroller();
  private contentScroller: Scroller = new Scroller();

  aboutToAppear() { this.loadHome(); }
  onPageShow() { this.reloadPersonal(); }
  private theme(): ThemePalette { return paletteFor(this.darkMode); }

  private showCatalogSkeleton(): boolean {
    return this.selectedTab !== 2 && this.query.trim().length === 0 &&
      this.status === '正在加载…' && this.sections.length === 0;
  }

  private async removeHistory(key: string): Promise<void> {
    this.failedRemovals = this.failedRemovals.filter((item: string) => item !== key);
    try {
      await PersonalStore.removeHistory(key);
    } catch (_) {
      hilog.warn(0x0000, 'MainPage', 'Unable to remove watch history');
      if (!this.failedRemovals.includes(key)) this.failedRemovals.push(key);
      return;
    }
    await this.reloadPersonal();
  }

  private failedHistory(): PersonalRecord[] {
    return this.history.filter((record: PersonalRecord) => this.failedRemovals.includes(record.mediaKey));
  }

  private async reloadPersonal(): Promise<void> {
    const records = await PersonalStore.readPersonal();
    this.favorites = records.favorites;
    this.history = records.history;
  }

  private openVideo(key: string): void {
    router.pushUrl({ url: 'pages/VideoPage', params: { mediaKey: key } }).catch(() => {
      this.status = '打开详情失败，请重试';
    });
  }

  private async loadHome(): Promise<void> {
    this.status = '正在加载…';
    try {
      this.sections = await this.repository.load();
      this.searchResults = searchCatalog(this.sections, this.query);
      this.status = this.sections.length > 0 ? '' : '暂无内容';
    } catch (error) {
      const message = String(error).replace('Error: ', '');
      this.status = '加载失败：' + message.slice(0, 80);
    }
  }

  private categoryLabels(): string[] {
    const labels: string[] = ['全部'];
    const baseSections = this.selectedTab === 1 ? this.sections.slice(0, 3) : this.sections;
    baseSections.forEach((section: HomeSection) => { labels.push(section.name); });
    return labels;
  }

  private visibleSections(): HomeSection[] {
    if (this.selectedTab === 2) return [];
    const base = this.selectedTab === 1 ? this.sections.slice(0, 3) : this.sections;
    if (this.selectedCategory > 0 && this.selectedCategory <= base.length) return [base[this.selectedCategory - 1]];
    return base;
  }

  private spotlightVideos(): HomeVideo[] {
    const base = this.visibleSections();
    return base.length > 0 ? base[0].videos.slice(0, 5) : [];
  }

  private pageTitle(): string {
    if (this.selectedTab === 0) return '影幕';
    return this.selectedTab === 1 ? '热门' : '我的';
  }

  private selectCategory(index: number): void {
    this.selectedCategory = index;
    this.showAllCategories = false;
    const offset = Math.max(0, (index - 1) * 76);
    this.categoryScroller.scrollTo({ xOffset: offset, yOffset: 0, animation: { duration: 260, curve: Curve.EaseOut } });
  }

  private resetSearch(): void {
    this.searchOpen = false;
    this.query = '';
    this.searchResults = [];
  }

  @Builder
  private topHeaderBar() {
    Row({ space: SPACE.sm }) {
      Row({ space: SPACE.sm }) {
        if (this.selectedTab === 0) {
          Row()
            .width(10)
            .height(10)
            .borderRadius(RADIUS.pill)
            .backgroundColor(this.theme().accent);
        }
        Text(this.pageTitle())
          .fontSize(22)
          .fontWeight(FontWeight.Bold)
          .fontColor(this.theme().textPrimary);
      }
      .alignItems(VerticalAlign.Center);

      Blank();

      Row({ space: 6 }) {
        Text(this.selectedTab === 2 ? (this.darkMode ? '☾' : '☀') : '◷')
          .fontSize(13)
          .fontColor(this.theme().accentText);
        Text(this.selectedTab === 2 ? (this.darkMode ? '深色' : '浅色') : '历史')
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.theme().textPrimary);
      }
      .height(36)
      .padding({ left: 12, right: 12 })
      .borderRadius(RADIUS.pill)
      .backgroundColor(this.theme().surface)
      .border({ width: 1, color: this.theme().outline })
      .onClick(() => {
        if (this.selectedTab === 2) {
          this.darkMode = !this.darkMode;
        } else {
          this.resetSearch();
          this.selectedTab = 2;
          this.reloadPersonal();
        }
      });
    }
    .width('100%')
    .padding({ left: SPACE.pageX, right: SPACE.pageX, top: 10, bottom: 8 })
    .alignItems(VerticalAlign.Center);
  }

  @Builder
  private categoryTabsBar() {
    Row({ space: SPACE.sm }) {
      Stack({ alignContent: Alignment.Start }) {
        Scroll(this.categoryScroller) {
          Row({ space: SPACE.sm }) {
            ForEach(this.categoryLabels(), (label: string, index: number) => {
              Text(label)
                .fontSize(13)
                .fontWeight(this.selectedCategory === index ? FontWeight.Bold : FontWeight.Medium)
                .fontColor(this.selectedCategory === index ? '#FFFFFF' : this.theme().textSecondary)
                .padding({ left: 14, right: 14, top: 8, bottom: 8 })
                .borderRadius(RADIUS.pill)
                .backgroundColor(this.selectedCategory === index ? this.theme().accent : this.theme().surface)
                .border({
                  width: 1,
                  color: this.selectedCategory === index ? this.theme().accent : this.theme().outline
                })
                .animation({ duration: 180, curve: Curve.EaseOut })
                .onClick(() => this.selectCategory(index));
            }, (label: string, index: number) => label + '_' + String(index));
          }
          .padding({ right: 20 });
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')
        .onDidScroll(() => {
          this.showCatLeftFade = this.categoryScroller.currentOffset().xOffset > 6;
        });

        if (this.showCatLeftFade) {
          Row()
            .width(20)
            .height(36)
            .linearGradient({
              direction: GradientDirection.Right,
              colors: [[this.theme().pageBg, 0.0], [this.theme().pageBgTransparent, 1.0]]
            })
            .hitTestBehavior(HitTestMode.None);
        }

        Row()
          .width(24)
          .height(36)
          .linearGradient({
            direction: GradientDirection.Left,
            colors: [[this.theme().pageBg, 0.0], [this.theme().pageBgTransparent, 1.0]]
          })
          .position({ x: '100%', y: 0 })
          .translate({ x: -24 })
          .hitTestBehavior(HitTestMode.None);
      }
      .layoutWeight(1)
      .height(38);

      Column() {
        Text('⊞')
          .fontSize(16)
          .fontColor(this.showAllCategories ? '#FFFFFF' : this.theme().textPrimary);
      }
      .width(36)
      .height(36)
      .justifyContent(FlexAlign.Center)
      .alignItems(HorizontalAlign.Center)
      .borderRadius(RADIUS.pill)
      .backgroundColor(this.showAllCategories ? this.theme().accent : this.theme().surface)
      .border({ width: 1, color: this.showAllCategories ? this.theme().accent : this.theme().outline })
      .onClick(() => {
        this.showAllCategories = !this.showAllCategories;
      });
    }
    .width('100%')
    .padding({ left: SPACE.pageX, right: SPACE.pageX, bottom: 8 });
  }

  @Builder
  private expandedCategoriesPanel() {
    Flex({ wrap: FlexWrap.Wrap }) {
      ForEach(this.categoryLabels(), (label: string, index: number) => {
        Text(label)
          .fontSize(13)
          .fontWeight(this.selectedCategory === index ? FontWeight.Bold : FontWeight.Medium)
          .fontColor(this.selectedCategory === index ? this.theme().accentText : this.theme().textPrimary)
          .padding({ left: 12, right: 12, top: 8, bottom: 8 })
          .margin({ right: SPACE.sm, bottom: SPACE.sm })
          .borderRadius(RADIUS.sm)
          .backgroundColor(this.selectedCategory === index ? this.theme().accentSoft : this.theme().surface2)
          .border({ width: 1, color: this.selectedCategory === index ? this.theme().accent : this.theme().outline })
          .onClick(() => this.selectCategory(index));
      }, (label: string, index: number) => 'all_' + label + '_' + String(index));
    }
    .width('calc(100% - 32vp)')
    .margin({ left: SPACE.pageX, right: SPACE.pageX, bottom: SPACE.md })
    .padding(SPACE.cardPad)
    .borderRadius(RADIUS.lg)
    .backgroundColor(this.theme().surface)
    .border({ width: 1, color: this.theme().outline });
  }

  @Builder
  private searchInputBar() {
    Row({ space: SPACE.sm }) {
      TextInput({ placeholder: '搜索片名或分区…', text: this.query })
        .fontColor(this.theme().textPrimary)
        .placeholderColor(this.theme().textSecondary)
        .backgroundColor(this.theme().surface)
        .borderRadius(RADIUS.pill)
        .border({ width: 1, color: this.theme().outline })
        .height(44)
        .layoutWeight(1)
        .onChange((value: string) => {
          this.query = value;
          this.searchResults = searchCatalog(this.sections, value);
        });

      if (this.query.length > 0) {
        Text('清空')
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.theme().accentText)
          .padding({ left: 10, right: 10, top: 10, bottom: 10 })
          .onClick(() => {
            this.query = '';
            this.searchResults = [];
          });
      }
    }
    .width('100%')
    .padding({ left: SPACE.pageX, right: SPACE.pageX, bottom: SPACE.md });
  }

  build() {
    Stack({ alignContent: Alignment.Bottom }) {
      Column() {
        this.topHeaderBar();

        if (this.searchOpen || this.query.trim().length > 0) {
          this.searchInputBar();
        } else if (this.selectedTab !== 2 && this.sections.length > 0) {
          this.categoryTabsBar();
          if (this.showAllCategories) {
            this.expandedCategoriesPanel();
          }
        }

        Stack({ alignContent: Alignment.Top }) {
          Scroll(this.contentScroller) {
            Column({ space: SPACE.section }) {
              if (this.query.trim().length > 0) {
                Text('搜索结果 · ' + String(this.searchResults.length))
                  .fontSize(17)
                  .fontWeight(FontWeight.Bold)
                  .fontColor(this.theme().textPrimary)
                  .width('100%');

                if (this.searchResults.length === 0 && (this.status === '' || this.status === '暂无内容')) {
                  Text('未找到匹配的视频')
                    .fontSize(14)
                    .fontColor(this.theme().textSecondary)
                    .width('100%')
                    .textAlign(TextAlign.Center)
                    .padding(24)
                    .borderRadius(RADIUS.lg)
                    .backgroundColor(this.theme().surface)
                    .border({ width: 1, color: this.theme().outline });
                } else {
                  ForEach(this.searchResults, (video: HomeVideo) => {
                    SearchResultCard({
                      darkMode: this.darkMode,
                      video: video,
                      onSelect: (key: string) => this.openVideo(key)
                    });
                  }, (video: HomeVideo) => 'sr_' + video.mediaKey);
                }
              } else if (this.selectedTab === 2) {
                MineProfilePanel({
                  darkMode: this.darkMode,
                  favorites: this.favorites,
                  history: this.history,
                  onOpenVideo: (key: string) => this.openVideo(key),
                  onToggleTheme: () => {
                    this.darkMode = !this.darkMode;
                  },
                  onJumpHot: () => {
                    this.resetSearch();
                    this.selectedTab = 1;
                    this.selectedCategory = 0;
                  }
                });
              } else {
                if (this.showCatalogSkeleton()) {
                  if (this.selectedTab === 0) {
                    HeroSpotlightSkeleton({ darkMode: this.darkMode });
                  }
                  SkeletonCardGrid({ darkMode: this.darkMode });
                } else if (this.status) {
                  Column({ space: SPACE.sm }) {
                    Text(this.status)
                      .fontSize(14)
                      .fontColor(this.status.includes('失败') ? this.theme().danger : this.theme().textSecondary);
                    if (this.status.includes('失败')) {
                      Button('点击重试')
                        .height(38)
                        .fontSize(13)
                        .fontWeight(FontWeight.Bold)
                        .fontColor('#FFFFFF')
                        .borderRadius(RADIUS.pill)
                        .backgroundColor(this.theme().accent)
                        .onClick(() => this.loadHome());
                    }
                  }
                  .width('100%')
                  .padding(SPACE.section)
                  .borderRadius(RADIUS.lg)
                  .backgroundColor(this.theme().surface)
                  .border({ width: 1, color: this.theme().outline });
                }

                if (this.selectedTab === 0 && this.spotlightVideos().length > 0) {
                  HeroSpotlightCard({
                    darkMode: this.darkMode, sectionName: this.visibleSections()[0]?.name || '',
                    items: this.spotlightVideos(),
                    onSelect: (key: string) => this.openVideo(key)
                  });
                }

                if (this.selectedTab === 0 && this.history.length > 0) {
                  Column({ space: SPACE.sm }) {
                    Row() {
                      Text('继续观看')
                        .fontSize(17)
                        .fontWeight(FontWeight.Bold)
                        .fontColor(this.theme().textPrimary);
                      Blank();
                      Text('全部 ›')
                        .fontSize(12)
                        .fontColor(this.theme().accentText)
                        .onClick(() => {
                          this.resetSearch();
                          this.selectedTab = 2;
                        });
                    }.width('100%');

                    ForEach(this.failedHistory(), (record: PersonalRecord) => {
                      Row({ space: SPACE.sm }) {
                        Text('删除《' + record.title + '》记录失败')
                          .layoutWeight(1)
                          .fontColor(this.theme().danger);
                        Button('重试删除')
                          .backgroundColor(this.theme().danger)
                          .fontColor('#FFFFFF')
                          .onClick(() => { this.removeHistory(record.mediaKey); });
                      }.width('100%');
                    }, (record: PersonalRecord) => 'retry_' + record.mediaKey);

                    Scroll() {
                      Row({ space: SPACE.md }) {
                        ForEach(this.history.slice(0, 8), (record: PersonalRecord) => {
                          ContinueWatchCard({
                            darkMode: this.darkMode,
                            record: record,
                            onSelect: (key: string) => this.openVideo(key),
                            onRemove: (key: string) => { this.removeHistory(key); }
                          });
                        }, (record: PersonalRecord) => 'cw_' + record.mediaKey);
                      };
                    }
                    .scrollable(ScrollDirection.Horizontal)
                    .scrollBar(BarState.Off)
                    .width('100%');
                  }.width('100%');
                }

                ForEach(this.visibleSections(), (section: HomeSection) => {
                  Column({ space: SPACE.md }) {
                    Row() {
                      Text(section.name)
                        .fontSize(17)
                        .fontWeight(FontWeight.Bold)
                        .fontColor(this.theme().textPrimary);
                      Blank();
                      Text(String(section.videos.length) + ' 部')
                        .fontSize(12)
                        .fontColor(this.theme().textSecondary);
                    }.width('100%');

                    VideoPosterGrid({
                      darkMode: this.darkMode,
                      videos: section.videos.slice(0, 12),
                      showRank: this.selectedTab === 1,
                      onSelect: (key: string) => this.openVideo(key)
                    });
                  }.width('100%');
                }, (section: HomeSection) => section.name);
              }
            }
            .width('100%')
            .alignItems(HorizontalAlign.Start)
            .padding({ left: SPACE.pageX, right: SPACE.pageX, top: 4, bottom: 108 });
          }
          .width('100%')
          .height('100%')
          .scrollable(this.showCatalogSkeleton() ? ScrollDirection.None : ScrollDirection.Vertical)
          .scrollBar(BarState.Off)
          .onDidScroll(() => {
            this.showTopFade = this.contentScroller.currentOffset().yOffset > 8;
          });

          if (this.showTopFade) {
            Row()
              .width('100%')
              .height(20)
              .linearGradient({
                direction: GradientDirection.Bottom,
                colors: [[this.theme().pageBg, 0.0], [this.theme().pageBgTransparent, 1.0]]
              })
              .hitTestBehavior(HitTestMode.None);
          }
        }
        .layoutWeight(1)
        .width('100%');
      }
      .width('100%')
      .height('100%');

      // 底部柔和透明渐隐，避免列表被悬浮舱硬切
      Row()
        .width('100%')
        .height(84)
        .linearGradient({
          direction: GradientDirection.Top,
          colors: [[this.theme().pageBg, 0.0], [this.theme().pageBgTransparent, 1.0]]
        })
        .hitTestBehavior(HitTestMode.None);

      CapsuleDock({
        darkMode: this.darkMode,
        selectedTab: this.selectedTab,
        searchActive: this.searchOpen,
        onTabChange: (index: number) => {
          this.selectedTab = index;
          this.selectedCategory = 0;
          this.showAllCategories = false;
          this.resetSearch();
          this.reloadPersonal();
        },
        onSearchClick: () => {
          this.searchOpen = !this.searchOpen;
          if (!this.searchOpen) {
            this.query = '';
            this.searchResults = [];
          }
        }
      });
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.theme().pageBg);
  }
}
