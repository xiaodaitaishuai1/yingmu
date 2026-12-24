import { paletteFor, RADIUS, SPACE, ThemePalette } from '../common/theme/CapsuleTheme';

export interface SheetOption {
  id: string;
  label: string;
  subtitle?: string;
  selected?: boolean;
  disabled?: boolean;
}

@Component
export struct CapsuleBottomSheet {
  @Prop darkMode: boolean = true;
  @Prop title: string = '';
  @Prop subtitle: string = '';
  @Prop primaryActionLabel: string = '';
  @Prop destructiveAction: boolean = false;
  @Prop options: SheetOption[] = [];
  onClose: () => void = () => {};
  onSelectOption: (id: string) => void = () => {};
  onPrimaryAction: () => void = () => {};

  private theme(): ThemePalette {
    return paletteFor(this.darkMode);
  }

  build() {
    Stack({ alignContent: Alignment.Bottom }) {
      Column()
        .width('100%')
        .height('100%')
        .backgroundColor(this.theme().scrim)
        .onClick(() => this.onClose());

      Column({ space: SPACE.md }) {
        Row()
          .width(38)
          .height(4)
          .borderRadius(RADIUS.pill)
          .backgroundColor(this.theme().surface2)
          .margin({ top: 4, bottom: 2 });

        Row() {
          Column({ space: 2 }) {
            Text(this.title)
              .fontSize(17)
              .fontWeight(FontWeight.Bold)
              .fontColor(this.theme().textPrimary);
            if (this.subtitle) {
              Text(this.subtitle)
                .fontSize(12)
                .fontColor(this.theme().textSecondary);
            }
          }
          .alignItems(HorizontalAlign.Start)
          .layoutWeight(1);

          Text('✕')
            .fontSize(15)
            .fontColor(this.theme().textSecondary)
            .width(34)
            .height(34)
            .textAlign(TextAlign.Center)
            .borderRadius(RADIUS.pill)
            .backgroundColor(this.theme().surface2)
            .onClick(() => this.onClose());
        }
        .width('100%')
        .alignItems(VerticalAlign.Center);

        Scroll() {
          Flex({ wrap: FlexWrap.Wrap }) {
            ForEach(this.options, (option: SheetOption) => {
              Column({ space: 3 }) {
                Text(option.label)
                  .fontSize(13)
                  .fontWeight(option.selected ? FontWeight.Bold : FontWeight.Medium)
                  .fontColor(option.selected ? this.theme().accentText : this.theme().textPrimary)
                  .maxLines(2)
                  .textOverflow({ overflow: TextOverflow.Ellipsis });
                if (option.subtitle) {
                  Text(option.subtitle)
                    .fontSize(11)
                    .fontColor(this.theme().textSecondary)
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis });
                }
              }
              .alignItems(HorizontalAlign.Start)
              .padding({ left: 12, right: 12, top: 10, bottom: 10 })
              .margin({ right: SPACE.sm, bottom: SPACE.sm })
              .constraintSize({ minWidth: 72, minHeight: 44 })
              .borderRadius(RADIUS.sm)
              .backgroundColor(option.selected ? this.theme().accentSoft : this.theme().surface2)
              .border({
                width: 1,
                color: option.selected ? this.theme().accent : this.theme().outline
              })
              .opacity(option.disabled ? 0.45 : 1)
              .onClick(() => {
                if (!option.disabled) {
                  this.onSelectOption(option.id);
                }
              });
            }, (option: SheetOption) => option.id + '_' + String(option.selected));
          }
          .width('100%');
        }
        .width('100%')
        .constraintSize({ maxHeight: 340 })
        .scrollBar(BarState.Off);

        if (this.primaryActionLabel) {
          Button(this.primaryActionLabel)
            .width('100%')
            .height(46)
            .fontSize(15)
            .fontWeight(FontWeight.Bold)
            .fontColor('#FFFFFF')
            .borderRadius(RADIUS.pill)
            .backgroundColor(this.destructiveAction ? this.theme().danger : this.theme().accent)
            .onClick(() => this.onPrimaryAction());
        }
      }
      .width('100%')
      .padding({ left: SPACE.pageX, right: SPACE.pageX, top: SPACE.sm, bottom: 24 })
      .borderRadius({ topLeft: RADIUS.sheet, topRight: RADIUS.sheet, bottomLeft: 0, bottomRight: 0 })
      .backgroundColor(this.theme().surface)
      .border({ width: { top: 1 }, color: this.theme().outline })
      .shadow({ radius: 28, color: '#4D000000', offsetX: 0, offsetY: -6 });
    }
    .width('100%')
    .height('100%')
    .transition(TransitionEffect.OPACITY.animation({ duration: 220, curve: Curve.EaseOut }));
  }
}

@Component
export struct FullscreenDrawer {
  @Prop title: string = '';
  @Prop subtitle: string = '';
  @Prop options: SheetOption[] = [];
  @Prop footerActionLabel: string = '';
  onClose: () => void = () => {};
  onSelectOption: (id: string) => void = () => {};
  onFooterAction: () => void = () => {};

  build() {
    Stack({ alignContent: Alignment.End }) {
      Column()
        .width('100%')
        .height('100%')
        .backgroundColor('#5C000000')
        .onClick(() => this.onClose());

      Column({ space: SPACE.md }) {
        Row() {
          Column({ space: 2 }) {
            Text(this.title)
              .fontSize(16)
              .fontWeight(FontWeight.Bold)
              .fontColor('#F4F5F7');
            if (this.subtitle) {
              Text(this.subtitle)
                .fontSize(11)
                .fontColor('#9CA3AF');
            }
          }
          .alignItems(HorizontalAlign.Start)
          .layoutWeight(1);

          Text('✕')
            .fontSize(14)
            .fontColor('#9CA3AF')
            .width(32)
            .height(32)
            .textAlign(TextAlign.Center)
            .borderRadius(RADIUS.pill)
            .backgroundColor('#22252E')
            .onClick(() => this.onClose());
        }
        .width('100%')
        .padding({ bottom: 4 });

        Scroll() {
          Column({ space: SPACE.sm }) {
            ForEach(this.options, (option: SheetOption) => {
              Row() {
                Column({ space: 2 }) {
                  Text(option.label)
                    .fontSize(13)
                    .fontWeight(option.selected ? FontWeight.Bold : FontWeight.Medium)
                    .fontColor(option.selected ? '#FF9447' : '#F4F5F7')
                    .maxLines(2)
                    .textOverflow({ overflow: TextOverflow.Ellipsis });
                  if (option.subtitle) {
                    Text(option.subtitle)
                      .fontSize(11)
                      .fontColor('#9CA3AF');
                  }
                }
                .alignItems(HorizontalAlign.Start)
                .layoutWeight(1);

                if (option.selected) {
                  Text('●')
                    .fontSize(10)
                    .fontColor('#FF7A1A');
                }
              }
              .width('100%')
              .padding({ left: 12, right: 12, top: 10, bottom: 10 })
              .borderRadius(RADIUS.sm)
              .backgroundColor(option.selected ? '#29FF7A1A' : '#22252E')
              .border({ width: 1, color: option.selected ? '#FF7A1A' : '#12FFFFFF' })
              .onClick(() => this.onSelectOption(option.id));
            }, (option: SheetOption) => option.id + '_' + String(option.selected));
          }
          .width('100%');
        }
        .layoutWeight(1)
        .width('100%')
        .scrollBar(BarState.Off);

        if (this.footerActionLabel) {
          Button(this.footerActionLabel)
            .width('100%')
            .height(40)
            .fontSize(13)
            .fontWeight(FontWeight.Bold)
            .fontColor('#FFFFFF')
            .borderRadius(RADIUS.pill)
            .backgroundColor('#FF7A1A')
            .onClick(() => this.onFooterAction());
        }
      }
      .width(280)
      .height('100%')
      .padding({ left: 16, right: 16, top: 16, bottom: 16 })
      .backgroundColor('#EB16181E')
      .backdropBlur(24)
      .border({ width: { left: 1 }, color: '#17FFFFFF' });
    }
    .width('100%')
    .height('100%');
  }
}

@Component
export struct VideoPanelOverlay {
  @Prop darkMode: boolean = true;
  @Prop fullscreen: boolean = false;
  @Prop title: string = '';
  @Prop subtitle: string = '';
  @Prop actionLabel: string = '';
  @Prop options: SheetOption[] = [];
  onClose: () => void = () => {};
  onSelectOption: (id: string) => void = () => {};
  onAction: () => void = () => {};

  build() {
    if (this.fullscreen) {
      FullscreenDrawer({
        title: this.title,
        subtitle: this.subtitle,
        options: this.options,
        footerActionLabel: this.actionLabel,
        onClose: () => this.onClose(),
        onSelectOption: (id: string) => this.onSelectOption(id),
        onFooterAction: () => this.onAction()
      });
    } else {
      CapsuleBottomSheet({
        darkMode: this.darkMode,
        title: this.title,
        subtitle: this.subtitle,
        primaryActionLabel: this.actionLabel,
        options: this.options,
        onClose: () => this.onClose(),
        onSelectOption: (id: string) => this.onSelectOption(id),
        onPrimaryAction: () => this.onAction()
      });
    }
  }
}
