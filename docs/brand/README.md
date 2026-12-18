# MarcoTV 品牌视觉手册
![MarcoTV：紫色三层叠卡与 Marco 家族字标](tv-wordmark-ink.png)

**规范版本：1.1.0 · 2026-12-19。** 本目录是 MarcoTV 视觉素材的唯一引用入口。MarcoTV 是电视桌面 Launcher，不是 MarcoMovie 播放器。

- [PDF 视觉手册](MarcoTV_Brand_Guide.pdf)：身份、颜色、组合、最小尺寸与固定文档模板。
- [可打印 PDF / HTML 模板](document-template.html) · [模板样式](document-template.css)
- [机器可读清单](brand-template.json)：获取素材路径、净空、尺寸、颜色和版式参数。

## 选用素材

| 场景 | 默认主文件 | PNG 兼容文件 |
| --- | --- | --- |
| 浅色 / 白底 / 纸张 | [Ink SVG](logo-horizontal-ink.svg) | [Ink PNG](tv-wordmark-ink.png) |
| 深色 / 暗色照片 | [White SVG](logo-horizontal-white.svg) | [White PNG](tv-wordmark-white.png) |
| 空间不足、App 图标 | [独立叠卡图标](app-icon-192.png) | 同左；产品名放在相邻可访问文本 |

SVG 字形全为轮廓，不依赖系统字体；两版使用同一轮廓、同一图文比例。Marco 字形沿用 [MarcoMovie 原始字标](https://github.com/Pilipala9919/MarcoMovie/blob/1b58eb2548029241ed853f03f7cc50b0d1d57a48/docs/images/brand-horizontal-light.png) 的字形、字距；大写 V 从原字标 v 的轮廓适配至大写高度，T 按同一粗细、平切端部及圆角配套。拼写固定为 **MarcoTV**，无空格。字标不是可任意套用的字体；正文仍使用系统可读字体。

### 组合与安全空间

- 主图形固定为紫色三层叠卡。只按比例缩放整体，不重排或裁分图形和文字，不调整 T/V 字距。不混入 MarcoMovie 的金属胶片、播放三角或电视天线。
- 四周外部净空至少为**可见图标高度的 1/4**。背景对比不足时换适合的深浅版本或加纯色底，不加描边、外发光或阴影。
- 屏幕上横版组合建议至少 **128 CSS px** 宽；电视 10 英尺界面建议至少 **192 px**；文档内页页眉高 **7.35 mm**。更小的空间用单图标和邻近文本。
- 品牌色：Ivory `#FCF7FE`、Lilac `#E5D2FF`、Lavender `#B694F6`、Violet `#8057D5`、Ink `#17162B`。暗底字标用 `#F8F5FF`。辅助文字的颜色由可读性决定。

## 文档固定模板

1. 从此目录复制 HTML 和 CSS，连同浅色 SVG 放在一起；只编辑模板标明的内容变量：系统标签、文档类型、标题、副标题、版本及正文。
2. 封面左上固定使用主组合，正文每页左上为同一组合，右上为「平台 / 文档类型」。保留页脚页码与标题层级。不要在某一册另外重画 Logo。
3. 页面尺寸 **170×227 mm**；上、左右、下边距为 **16/15/17 mm**。封面图标组合高 **27 pt**；正文页眉 **7.35 mm**。详细参数以 JSON/CSS 为准。
4. HTML 样例可直接浏览。导出每页重复页眉的 PDF，推荐 `weasyprint document-template.html 输出.pdf`；打印引擎须支持 CSS running elements。有专用排版引擎时，依同一几何规格固定页眉。
5. 新品牌引用只取此目录。生产或历史交付需固定 Git 提交 SHA 并记录规范版本；不要拿 README 截图、旧 PDF 页眉、历史横幅或安装包内截图当新素材。

历史横幅和已发布安装包保留原样，用于归档，不是新项目的字标来源。品牌资产修改时应同时更新 SVG、PNG、PDF、模板清单和预览，检查浅底与暗底以及小尺寸。
