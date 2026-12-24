import { paletteFor, RADIUS, SPACE, ThemePalette } from '../common/theme/CapsuleTheme';

export interface DockTabItem {
  label: string;
  symbol: string;
}

@Component
export struct CapsuleDock {
  @Prop darkMode: boolean = true;
  @Prop selectedTab: number = 0;
  @Prop searchActive: boolean = false;
  tabs: DockTabItem[] = [
    { label: '首页', symbol: '⌂' },
    { label: '热门', symbol: '✦' },
    { label: '我的', symbol: '◎' }
  ];
  onTabChange: (index: number) => void = () => {};
  onSearchClick: () => void = () => {};

  private theme(): ThemePalette {
    return paletteFor(this.darkMode);
  }

  build() {
    Row({ space: SPACE.md }) {
      Row({ space: 4 }) {
        ForEach(this.tabs, (item: DockTabItem, index: number) => {
          Row({ space: 5 }) {
            Text(item.symbol)
              .fontSize(15)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.selectedTab === index ? this.theme().dockActiveFg : this.theme().dockInactive);
            Text(item.label)
              .fontSize(13)
              .fontWeight(this.selectedTab === index ? FontWeight.Bold : FontWeight.Medium)
              .fontColor(this.selectedTab === index ? this.theme().dockActiveFg : this.theme().dockInactive);
          }
          .layoutWeight(1)
          .height(44)
          .justifyContent(FlexAlign.Center)
          .alignItems(VerticalAlign.Center)
          .borderRadius(RADIUS.pill)
          .backgroundColor(this.selectedTab === index ? this.theme().dockActiveBg : Color.Transparent)
          .animation({ duration: 180, curve: Curve.EaseOut })
          .onClick(() => this.onTabChange(index));
        }, (item: DockTabItem) => item.label);
      }
      .layoutWeight(1)
      .height(56)
      .padding(6)
      .borderRadius(RADIUS.pill)
      .backgroundColor(this.theme().dockBg)
      .backdropBlur(24)
      .border({ width: 1, color: this.theme().dockOutline })
      .shadow({
        radius: this.darkMode ? 26 : 20,
        color: this.darkMode ? '#73000000' : '#1A18181B',
        offsetX: 0,
        offsetY: this.darkMode ? 10 : 6
      });

      Column() {
        Text(this.searchActive ? '✕' : '⌕')
          .fontSize(this.searchActive ? 17 : 22)
          .fontWeight(FontWeight.Bold)
          .fontColor(this.theme().dockSearchFg);
      }
      .width(56)
      .height(56)
      .justifyContent(FlexAlign.Center)
      .alignItems(HorizontalAlign.Center)
      .borderRadius(RADIUS.pill)
      .backgroundColor(this.theme().dockSearchBg)
      .backdropBlur(24)
      .border({ width: 1, color: this.theme().dockSearchOutline })
      .shadow({
        radius: this.darkMode ? 24 : 18,
        color: this.darkMode ? '#59FF7A1A' : '#26FF7A1A',
        offsetX: 0,
        offsetY: 8
      })
      .animation({ duration: 180, curve: Curve.EaseOut })
      .onClick(() => this.onSearchClick());
    }
    .width('100%')
    .padding({ left: SPACE.pageX, right: SPACE.pageX, bottom: 14, top: 6 });
  }
}
