# Marco TV 资源与署名

作者：Pilipala · 2026-10-24

## 原创生成壁纸

以下静态图像由 Pilipala 为 Marco TV 使用图像生成工具制作，作为项目资源按 GPL-3.0-only 发布。它们是生成图像，不是真实地点拍摄或相机实拍。

| 名称 | 文件 | 画面 |
| --- | --- | --- |
| 雾蓝海岸 | `app/src/main/assets/wallpapers/coast.jpg` | 深蓝海岸、薄雾和安静的海面 |
| 暖沙丘 | `app/src/main/assets/wallpapers/dunes.jpg` | 蓝调时刻的暖色沙丘 |
| 极夜山脊 | `app/src/main/assets/wallpapers/aurora.jpg` | 云海、山脊及微弱极光 |
| 峡谷 | `app/src/main/assets/canyon.jpg` | 暗色砂岩峡谷 |
| 圣诞松林 · 圣诞姐姐 | `app/src/main/assets/wallpapers/christmas-sister-forest.jpg` | 皮克斯半写实 3D 圣诞姐姐、金铃、麋鹿、圣诞树与飘雪松林 |
| 暖灯木屋 · 圣诞姐姐 | `app/src/main/assets/wallpapers/christmas-sister-cabin.jpg` | 皮克斯半写实 3D 圣诞姐姐、金铃、麋鹿、圣诞树与暖灯木屋 |

图像中不含时钟、应用图标或桌面组件，运行时按画幅居中覆盖。桌面、时间及动画由应用实时绘制。

### 节日致谢舞台与桌面圣诞装扮资源（2026 圣诞）

`app/src/main/assets/christmas/` 下的 11 张分层 WebP 图像（`pine.webp`、`cards.webp`、`santa.webp`、`bokeh.webp`、`pocket.webp`、`flap.webp`、`seal.webp`、`paper.webp`、`santa_hat.webp`、`clock_bells.webp`、`clock_snowman.webp`）由 Pilipala 为 Marco TV 原创生成并分层制作，按 GPL-3.0-only 随仓库发布，分别供 `ChristmasThanksView` OpenGL ES 2.0 混合舞台与遥控器交互拆信、`HomeView` / `FolderOverlay` / `AllAppsDrawer` 焦点卡片立体圣诞帽装扮，以及 `ClockScene` 右上角时间金色铃铛与迷你雪人环绕装扮实时合成使用。
`app/src/main/assets/brand/` 下的 `tv-wordmark-white.png` 与 `tv-wordmark-ink.png` 自 [MarcoTV 品牌视觉手册 v1.1.0](docs/brand/README.md)（基准修订 `a2f48dd`）标准横版字标等比导出，不作任何字形重排或描边改动。

## 品牌视觉与图标

新素材与文档须从 [MarcoTV 品牌视觉手册 v1.1.0 与固定模板](docs/brand/README.md) 引用同一轮廓字标。以下为已发布应用资源的历史说明。

应用图标（全密度 PNG 与 Android 8.0+ 自适应图标）、Android TV 横幅（`app_banner.png`）、设置页与桌面顶栏三层斜叠卡片徽标以及网页图标均统一采用 Pilipala 原创 **MarcoTV 紫调三层叠卡（Purple Stacked Cards）** 品牌视觉系统（色彩规范：Ivory `#FCF7FE`、Lilac `#E5D2FF`、Lavender `#B694F6`、Violet `#8057D5`、Ink `#17162B`），按 GPL-3.0-only 随仓库发布。

历史版本曾参考 Google Material Design Icons 的 Apache License 2.0 原始许可文件仍保留于 [licenses/Material-Icons-Apache-2.0.txt](licenses/Material-Icons-Apache-2.0.txt)。Android 系统字体由电视系统提供，不随项目分发。

卡片名称、图标和横幅在运行时读取用户设备已安装的应用，不预置进项目。相关品牌和权利归各自所有者。完整声明见 [NOTICE](NOTICE)。
