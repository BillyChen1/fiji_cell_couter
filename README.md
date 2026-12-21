# Fiji 荧光细胞计数工具

从 RGB 荧光切片中统计指定区域（ROI）内的细胞核数、阳性候选数和阳性率。可读取已有的 PNG 二值掩膜或 ImageJ 面积选区，批量处理或单图重跑。每次运行独立保存结果、参数和可回查的核周选区。

[快速开始](#快速开始) · [结果判读](#结果判读) · [处理流程与原理](PROCESSING.md) · [调参手册](TUNING.md) · [开发计划](TODO.md)

**适用范围**　蓝通道标记细胞核，红或绿通道标记核周信号。程序用一个分割核近似一个细胞，用核周荧光筛选阳性候选。多核细胞、重叠核或弥散背景可能影响计数。正式比较前，请用人工标注和同批对照验证每种标记物的判定标准。

## 快速开始

### 1. 准备一张图和一份选区

准备带有 Groovy 脚本支持的 Fiji。下载或克隆整个项目，保留 [Batch.groovy](Batch.groovy) 与 [settings.properties](settings.properties) 的相对位置。仓库不包含样本。首次运行建议先选一张熟悉的图片。

| 位置示例 | 输入要求 |
| --- | --- |
| `origin/sample_cd3_01.tif` | 单平面 24 位 RGB TIFF，支持 .tif 和 .tiff。请先将堆栈或多通道原始数据按实验记录转换为合适的 RGB 图像 |
| `png_mask/sample_cd3_01.png` | PNG 模式。与原图同尺寸、同方向的 8 位灰度 PNG。白色 255 纳入，黑色 0 排除，多个白区合并统计 |
| `roi_mask/sample_cd3_01.roi` | ROI 模式。与原图同坐标的 ImageJ 面积 ROI，每张图一个文件，可包含多个子区域 |
| `output/` | 自动创建各次运行的子目录，请确保可写 |

两种选区只需准备一种。脚本按 `origin/` 顶层文件的主名配对，不递归。请避免同名的 .tif 和 .tiff 共存。PNG 掩膜可由任意工具生成。升级已有项目时，将原有的 PNG 和 ROI 文件分别放入 `png_mask/` 和 `roi_mask/`。历史输出无需改名。

**保存手绘选区**　在 Fiji 打开原始 TIFF，用多边形或自由手绘工具圈出闭合区域，按 T 加入 ROI Manager。只选中该条目，通过 More → Save 保存同名 .roi。不要对绘图用的原图重采样或裁剪。点、线、空选区及越界选区无法用于统计。

### 2. 在 Fiji 中运行

1. 打开 File → New → Script，在脚本编辑器中通过 File → Open 打开 `Batch.groovy`，语言选 Groovy，点击 Run。
2. 在目录选择框选中包含 `origin/` 和 `settings.properties` 的项目根目录。
3. 在 Mode 选默认的 **PNG Mask (PNG)** 或 **ROI Mask (.roi)**。Image 先选一张图，Override 留空，确认运行。
4. 打开新生成的 `output/<时间戳>_<png_mask或roi_mask>_<single或batch>/`，按下文复核。确认参数后再选 ALL 运行整批。

ROI 批量模式会跳过缺少 ROI 的图并记为 SKIP。ROI 单图缺少 ROI 或 PNG 模式缺少 PNG 会记为 ERROR。两种模式不会互相回退。

### 3. 可选的 Windows 命令行

在项目根目录打开 PowerShell。[Run.ps1](Run.ps1) 调用 PATH 中的 Java 和 Fiji 自带的 ImageJ、Groovy JAR。可用 `java -version` 检查 Java。本项目测试环境为 Java 21、ImageJ 1.54p、Groovy 4.0.23。若 Fiji 安装位置与脚本默认值不同，每次调用时加上 `-Fiji` 并指向含 jars 的目录。

```powershell
# PNG 单图。将示例路径和图片主名替换为本机值
.\Run.ps1 -Mode png_mask -Fiji 'C:\Fiji.app' -Image sample_cd3_01

# 使用脚本默认的 Fiji 路径，分别运行两种批量模式
.\Run.ps1
.\Run.ps1 -Mode roi_mask

# 只重跑一张手绘 ROI 图片，临时修改峰显著度
.\Run.ps1 -Mode roi_mask -Image sample_cd3_01 -Override 'prominence=7'
```

## 参数设置

[配置文件](settings.properties) 每行填写一项 `键=值`，小数用英文句点。每个键独立生效，优先级从高到低为 **本次 Override → 图片主名 → 标记物 → 全局默认**。标记物按文件名中以下划线分隔的 cd3、cd11c、ly6g 识别，忽略大小写，其余归为 other。

```properties
# 示例。修改已有全局项，再按需追加例外项
prominence=9
cd11c.channel=G
sample_cd3_01.prominence=7
```

| 环节 | 默认参数 |
| --- | --- |
| 分割蓝色细胞核 | `smooth=3`、`background=16`、`threshold=5`、`prominence=9`、`minArea=100` |
| 测量核周荧光 | `channel=auto`、`radius=6`、`minRing=50` |
| 判断阳性 | `cut=80`、`percent=20` |
| 空间标定 | `um=0.5`，单图例外见配置文件，未知时设为 0 |

Fiji 的 Override 支持空格分隔，如 `smooth=3 prominence=7`。PowerShell 的 -Override 只用于单图，多项写成 `-Override 'smooth=3','prominence=7'`。单图结果独立保存，不自动替换历史汇总。要复现整批结果，将验证过的例外写入根目录配置后重新运行。详见[逐项调参和常见问题](TUNING.md)。

## 结果判读

**先看运行日志，再检查图像，最后读取统计表。** 每次运行生成以下文件。

| 文件 | 用途 |
| --- | --- |
| `run.log` | 每张进入分析的图片都有一行 `PARAMS`，列出合并配置和临时覆盖后的全部参数。`OK` 行的 `actual_channel` 为实际测量通道。`SKIP` 和 `ERROR` 行说明跳过或失败原因 |
| `summary.csv` | 每张成功图片一行。包含图像尺寸、标记物、实际通道 Channel、选区来源 `ROI_mode`（`png_mask` 或 `roi_mask`）和实际参数 `cfg_*` |
| `settings.properties` | 运行时根配置快照。临时覆盖值请查 `run.log` 或 `summary.csv` |
| `<图片主名>/roi.png` | 缩略预览。白线为选区边界，先检查是否错位 |
| `overlay.png` | 原尺寸核轮廓。黄色为阳性候选，青色为阴性，橙色为待定，白色为选区边界 |
| `nuclei.png`、`positive.png` | 全尺寸二值图，分别显示所有纳入核及其中的阳性候选核 |
| `cells.csv`、`rings.zip` | 逐核位置、面积、信号、分类及对应的核周测量选区。核周面积为零时没有对应 ROI |
| `source.roi`、`roi_mask.png` | 仅ROI 模式保存的选区副本及其全尺寸二值掩膜 |

### 核心指标

脚本在整图蓝通道做高斯差分和 Find Maxima 分割，按四邻域识别核。取整后的核质心落在 ROI 内且核面积大于 minArea 才计数。边缘核保留完整轮廓，核周测量仅使用 ROI 内的非核像素。重叠区域分给最近的核，等距像素舍弃。

| 字段 | 定义 |
| --- | --- |
| ROI_px2 | 选区白色像素数，包含选区内未扣除的空白 |
| Total | 纳入核数，等于 Positive + Negative + Uncertain |
| Positive / Negative | 可判读核中，核周达标像素比例达到 / 未达到 percent 的数量 |
| Uncertain | 核周可用面积小于 minRing 的核数 |
| Positive_pct | 100 × Positive / (Positive + Negative)。排除待定，无可判读核时为 NA |
| ROI_mm2 / Positive_per_mm2 | 已知正方形像素尺寸时，面积为 ROI_px2 × um² / 1,000,000，候选密度为 Positive / ROI_mm2。未标定时两项为 NA，无可判读核时密度为 NA |

例如 100 个核中有 18 个候选、72 个阴性和 10 个待定，阳性率为 18 / 90 = **20%**。密度分母始终使用整个 ROI 面积。当前仅支持手填统一像素边长，详见[标定计划](TODO.md)。

### 复核与排错

- **汇总行数偏少**　检查 run.log。Status 为 FULL_MASK 表示整图入选，NO_CLASSIFIED 表示无可判读核，SCREEN 表示初筛完成。全白掩膜优先显示 FULL_MASK。Duplicate_of 标记本次运行中原图与选区文件内容均相同的先前图片，不会自动去重。
- **核数异常**　查看 Small_excluded（过小被排除）、Large（核面积超过 2,000 px²）和 Borderline（距阳性比例阈值不超过 5 个百分点）。在 cells.csv 的 Review 中查找 edge、large、borderline。重分割后 ID 可能变化。
- **核对单个候选**　在 Fiji 对原图执行 Image → Color → Split Channels，选择汇总表 Channel 对应的通道。通过 ROI Manager → More → Open 加载 rings.zip，按 cells.csv 的 ID 选 Cell 条目。将阈值设为 cut 到 255，保留灰度图，不点 Apply。在 Analyze → Set Measurements 勾选 Area fraction，取消 Limit to threshold，按 M。结果 %Area 应与 Signal_percent 一致，即 100 × Above_cut_px2 / Ring_px2。

## 数据管理

Git 仅保留四个数据目录的 .gitkeep。请独立备份原图、选区及分析结果。配置文件会被跟踪，提交单图参数前请检查图片主名是否需要脱敏。
