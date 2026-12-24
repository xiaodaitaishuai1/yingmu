# 横向滚动统一需求

[共享交互规格](../design/patterns/horizontal-scroll.md) · [设备验收与复验命令](../validation/horizontal-scroll.md)

本次覆盖首页和短剧分类、追番日期、首页和追番的继续观看条带、热门番剧、搜索集数预览、播放器溢出按钮及选集轨。分类、日期和选集在选中时平滑移向视口中心，刷新数据保留手动滚动位置。分页轮播、图片浏览、固定标签及纵向滚动按各自交互处理。

| 编号 | 用户原话或原意 | 状态 | 代码位置 | 验收证据 |
|---|---|---|---|---|
| #1 | 将之前的选集水平滚动与边缘渐隐应用到所有横向滚动的标签及组件 | 已完成 | Android 共享横向滚动容器及各页面入口 | API 35 手机和平板各通过 2 项设备测试，覆盖实际选集轨、分类栏和共享控件。截图与复验步骤见 [验收记录](../validation/horizontal-scroll.md) |
| #2 | 补充项目规则，避免以后出现不一致 | 已完成 | [项目规则](../../AGENTS.md)、[横向滚动与边缘渐隐](../design/patterns/horizontal-scroll.md) | 核对规则入口、值资源、组件和验收要求 |
| #3 | 在新检出中直接运行横向滚动设备验收 | 已验收 | `HorizontalScrollDeviceTest.kt:38` | 设备测试已从 `androidTest` 构建并在两种尺寸运行。截图路径及复验命令见 [验收记录](../validation/horizontal-scroll.md) |
