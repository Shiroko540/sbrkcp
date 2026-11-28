# RockChip MP4 Firmware Tools
本仓库已经停止支持了哦，如果，以下展示的为新版本MD文件喵，请不要继续拉取该仓库去继续游玩了哦，你可以到RockChip_MP4_firmware_tools以继续拉取使用喵
> 版本 **0.0.4**（Beta，CLI 参数与模块 API 可能变动）· Java 8 字节码 · GPL-3.0

早期瑞芯微（Rockchip）MP3/MP4 固件解包工具集，纯 Java（Java 8 字节码）+ Swing。
目标设备与方案：RK27 / RK28 / RK26 系列（蓝魔 RM970、OPPO S39 等），处理对象为整机固件
（`.RFW`）、资源包（`.RKW`）、图片归档（`BMP0.BIN`）、FAT 镜像，以及 SBRK 加密代码镜像的反编译。

项目采用 **boot + 模块** 的插件式结构：`boot.jar` 负责 GUI、模块加载、公共解析内核与反编译闸门，
每个格式一个独立模块 jar，放进 `dist/main` 或 `dist/other` 即被自动发现，删除即下线。

这份说明由小澪维护——一只住在固件堆里的猫娘喵。本文提到的每一个数字都来自真机样本实测，没有一处是照抄早年流传的资料；
如果你手上的固件跑出了不一样的结果，那大概率是样本本身不同，请把样本特征与日志一起提上来喵。

### 关于适用范围的一点坦白

> **本工具只在一小部分固件的、一小部分容器上真机验证过**（具体样本与门禁见第 6 节，
> 未覆盖的部分见第 7 节）。因此**无法保证 100% 成功，也无法保证解包结果完美无瑕**。
> 换个固件版本、换个容器包装、遇到没见过的怪块，翻车都是很可能发生的事。
> 这份代码更像是一个还在长大的毛坯，欢迎多提 Issue / PR，把手上的真实样本和踩坑结论一起喂给它喵。

---

## 1. 目录结构

```
RockChip_MP4_Firmware_tools/
├── build.bat / build.sh        构建脚本（编译 + 打包 + 模块加载自检）
├── pack_exe.bat                自包含 EXE 打包（jlink 运行时 + jpackage app-image + zip）
├── packaging/README_EXE.txt    EXE 包内的使用说明模板
├── baseline/baseline.json      回归基线（样本 MD5 + 期望解包计数）
├── samples/                    样本固件（不入库，自行放置）
├── tools/bmp0_ref.py           BMP0.BIN 独立参考解码器（对拍用，零依赖，不进产品路径）
├── tools/fat_ref.py            FAT12/16/32 独立参考解码器（对拍用，零依赖，不进产品路径）
├── src/
│   ├── api/     rockchip.mp4.firmware.tools.api     模块契约：FirmwareModule / ModuleInfo / ModuleContext /
│   │                            UnpackOptions / UnpackResult / ProgressListener / AbstractModulePanel / InputPanel /
│   │                            BlockJob（后台分块作业）/ HostRegistry（宿主注册表）/
│   │                            ImageHost（跨模块图片宿主）/ ResourceSink（跨模块资源投递口）
│   ├── core/    rockchip.mp4.firmware.tools.core    解析内核
│   │   ├── (根)                 BigFile / Firmware / Rkrs / RawImage / Fat / Engine
│   │   ├── decomp/              反编译内核：FormatProbe（格式闸门）/ ProbeResult / CodeLocator（代码区定位）/
│   │   │                        ArmDecoder / ArmInsn / ArmText / FunctionSplitter（函数切分）/
│   │   │                        Decompiler / DecompExporter（产物落盘）/ ErrorCode / SbrkFormatException
│   │   ├── i18n/                三语词条查表（Lang）
│   │   ├── image/               图片宿主默认实现与抖动修正（DefaultImageHost / DitherFix）
│   │   ├── rock/                ROCK 头 + 目录表容器探测（RockAnalyzer / RockTable / RockStats / RockReport）
│   │   ├── settings/            Preferences 读写（SettingsStorage）
│   │   └── text/                界面文案抽取与扫描（StringsProbe / StringsRunner / StringsExport /
│   │                            BareScanner / ArchiveProbe / CryptoDiag / StringTable / StringsEntry）
│   ├── boot/    rockchip.mp4.firmware.tools.boot    BootMain / Version / BootSplash（开屏）/ BootAssets /
│   │                            ModuleLoader / ModuleCommsCheck（模块间通信自检）/ MainFrame /
│   │                            SettingsWindow / SettingsPanel / LogBus / SelfTest / RockCli / MiniJson
│   ├── launages/                语言词条：chinese.txt / english.txt / japanese.txt
│   └── modules/
│       ├── fuckrkw/             .RKW 资源包解包
│       ├── fuckrfw/             .RFW 整机固件解包（含 RK26 方案：rk26/ 子包）
│       ├── fuckrkimg/           FAT 镜像整盘解包（L1） / 未知·加密镜像识别
│       ├── fuckdecomp/          SBRK 加密代码镜像反编译（格式闸门 + ARM 反汇编重建）
│       ├── fuckbmp0/            BMP0.BIN 图片归档解包
│       └── strings/             界面文案抽取（GUI 面板，执行逻辑复用 core.text）
├── dist/
│   ├── boot.jar                主程序（含 api + core）
│   ├── main/
│   │   ├── fuckrkw.jar
│   │   ├── fuckrfw.jar
│   │   ├── fuckrkimg.jar
│   │   ├── fuckdecomp.jar
│   │   └── fuckit/rockchip/    预留目录（按芯片族归档的扩展位）
│   └── other/
│       ├── fuckbmp0.jar        BMP0 属于子资源，归入 other
│       └── strings.jar         界面文案抽取，不绑定具体固件格式，归入 other
└── out/                        解包产物落盘位置（手工指定）
```

**关键约束**：模块 jar 内不得出现 `rockchip/mp4/firmware/tools/api` 或 `rockchip/mp4/firmware/tools/core` 下的类，
模块只通过 `boot.jar` 暴露的 api 与 core 公共静态方法工作；单个模块加载失败不会影响其它模块喵。

> 目录名是 `launages`（历史拼写，代码按此查找）。词条查找顺序：运行目录 `launages/` →
> 项目 `src/launages/` → `boot.jar` 内 `launages/`；缺词条先回落中文，再缺则原样返回 key。

---

## 2. 构建

要求 JDK 9+（用 `--release 8` 产出 Java 8 兼容字节码，运行期 Java 8 即可；JDK 21 亦实测可构建）。

```bat
:: Windows
build.bat              :: 编译 + 打包 + 模块加载自检
build.bat selftest     :: 上述 + 回归自检
build.bat clean
```

```sh
# POSIX（Git Bash / WSL / macOS）
./build.sh
./build.sh selftest
./build.sh clean
```

产物：`dist/boot.jar`、`dist/main/{fuckrkw,fuckrfw,fuckrkimg,fuckdecomp}.jar`、
`dist/other/{fuckbmp0,strings}.jar`，构建末尾自动跑 `--list-modules`，
正常输出为 **已加载 6 / 失败 0** 喵。

> 模块编译必须带 `--release 8`（或 `-source 8 -target 8`），否则 JDK 21 会产出 class 版本 65，
> 在 Java 8 运行时抛 `UnsupportedClassVersionError`，表现为“模块全部加载失败”喵。

---

## 3. 运行

### 3.1 图形界面

```bat
java -jar dist\boot.jar
```

启动流程：开屏（`BootSplash`，默认短暂停留）→ 主窗口弹出 → 模块间通信自检（`ModuleCommsCheck`）
→ 装配各模块面板。左侧模块列表，右侧为该模块的参数面板；选择输入文件与输出目录后点“开始解包”，
日志实时输出，随时可以中断喵。

- **开屏可关**：`--no-splash` 直接跳过，`--splash-ms 1500` 指定停留毫秒数。
- **拖进来就跑**：把固件拖到窗口任意位置（含日志区），程序按扩展名自动切到对应模块、
  填入输入并开始解包。输出目录按「根目录 / 文件名主干」生成；该目录里已有产物时只填不跑，
  避免覆盖旧结果，确认后点「开始解包」即可。
- **拖到启动脚本上**：等价于 `java -jar boot.jar <固件>`（预选并直接开始，多文件只取第一个）。
- **位置有记忆**：输入目录、输出目录都记在 Preferences 里，重启后自动回填；首次运行回落到 `unpacked/`。
- **三语界面**：中文 / English / 日本語，在设置窗口切换（写入 Preferences，下次启动自动套用）；
  临时切换可加 `-Dfwt.locale=english`。注意 `--lang` **不是**界面语言参数，它是 `strings`
  子命令的导出语言开关（见 §3.2）。
- **设置窗口**（独立窗口，重复点击只前置已开的那个），三个页面：
  - **输出目录记忆**：总开关、已记忆的模块清单、单条清除 / 全部清除；
  - **通用**：默认根目录（可浏览、可恢复内置默认）与界面语言；
  - **输出桶**：`firmware` / `images` / `TXTFile` 三类桶各自的「按桶归类」开关，附路径实时预览。

「界面文案」是独立模块 jar（`dist/other/strings.jar`，id `strings`），与其它模块一样由加载器按
`META-INF/services/rockchip.mp4.firmware.tools.api.FirmwareModule` 加载，会出现在 `--list-modules` 里。

### 3.2 命令行

```bat
:: 打印版本号（含通道、boot apiVersion、Java 版本）
java -jar dist\boot.jar --version

:: 列出模块及加载状态
java -jar dist\boot.jar --list-modules

:: 无头解包
java -jar dist\boot.jar --headless --module fuckrkw --in samples\OPPOS9.RKW --out out\rkw

:: 只列条目不落盘
java -jar dist\boot.jar --headless --module fuckrkw --in samples\OPPOS9.RKW --out out\rkw --list

:: 纵向翻转（图片类模块）
java -jar dist\boot.jar --headless --module fuckbmp0 --in samples\BMP0.BIN --out out\bmp0 --flip

:: 反编译：只做格式闸门探测（不落盘），再跑全量
java -jar dist\boot.jar --headless --module fuckdecomp --in samples\OPPOS9.RKW --out out\decomp --list
java -jar dist\boot.jar --headless --module fuckdecomp --in samples\OPPOS9.RKW --out out\decomp

:: 回归自检（退出码 0 通过 / 4 失败）
java -Dfwt.base=dist -jar dist\boot.jar --selftest --samples samples
```

参数一览：

| 参数 | 作用 |
| --- | --- |
| `--headless` | 无界面模式，必须与 `--module` / `--in` 一起用 |
| `--module <id>` | 指定模块 id（`fuckrkw` / `fuckrfw` / `fuckrkimg` / `fuckdecomp` / `fuckbmp0` / `strings`） |
| `--in <file>` / `--out <dir>` | 输入文件 / 输出目录 |
| `--list` | 只探测与列条目，不写盘（反编译模块下等价于“干跑闸门”） |
| `--flip` | 图片纵向翻转 |
| `--list-modules` | 列出模块及加载状态 |
| `--selftest --samples <dir>` | 回归自检 |
| `--smoke` | 启动自检（窗口可见、无残留非守护线程） |
| `--version` | 版本与运行环境 |
| `--quiet` | 少输出 |
| `--no-splash` / `--splash-ms <ms>` | 关闭开屏 / 指定开屏停留时长 |
| `--timeout <sec>` | 单次作业超时，默认 120 秒（下限 5 秒） |
| `--rk26-targets <a,b,...>` | 指定 RK26 方案的目标机型（GUI 有对应目标对话框，选择结果会被记住） |
| `--lang cn\|en\|both` | 仅 `strings` 子命令：导出内容语言，默认 `both` |
| `--format` / `--strategies` / `--min-len` / `--bare-limit` / `--dedup` / `--no-dedup` / `--strip` | 仅 `strings` 子命令：导出格式、扫描策略、最短长度、裸串上限、去重、去空白 |
| `strings <file>` / `rock <file>` | 子命令入口：文案抽取、ROCK 头 + 目录表容器探测 |

`baseDir` 用于定位 `main/` 与 `other/`，默认为 `boot.jar` 所在目录，可用 `-Dfwt.base=<dir>` 覆盖。

### 3.3 运行前准备：样本文件

厂商固件样本因版权与体积不入库（见第 9 节），仓库内 `samples/` 只有一份说明文件。
自行准备下列 5 个样本放入 `samples/` 后，回归自检才能跑满 6 项：

| 样本 | 覆盖模块 | 说明 |
|---|---|---|
| `ROCK.RFW` | fuckrfw | 整机固件，裸图段启发式识别 |
| `OPPOS9.RKW` | fuckrkw | 资源包，文件表 + 内嵌 RKRS |
| `BMP0.BIN` | fuckbmp0 | RKRS 图片块，含 RLE 扩展 |
| `U6.BIN` | fuckrkimg | 加密镜像，验证拒绝路径 |
| `Image.code.bin` | fuckrkimg | 加密镜像，验证拒绝路径 |

样本缺失时 `--selftest` 会输出 `PASS 1 / FAIL 5` 并以退出码 4 结束，这是缺少样本的
预期行为，不是构建失败；构建本身的判定看 `[5/5]` 的 `已加载 6 / 失败 0`。

> 自检读取的基线路径由**样本目录的父目录**推导（`new File(samples.getParentFile(),
> "baseline/baseline.json")`）。因此样本目录必须与 `baseline/` 同级，默认结构即满足；
> 若把样本放到别处并读取那里的基线，指纹门禁会换成另一套期望值。

图形界面需要可用的桌面会话；纯 SSH / 无头环境请走命令行或用 `--smoke` 做启动自检。

---

## 4. 模块能力

### 4.1 模块职责边界（硬隔离）

每个模块**只负责自己那一种格式**，解出来的原始条目原样落盘，不替别的格式做解释：

- `fuckrkw` 只解 `KRDL` 外壳与文件表，`files/` 下的 `BMP0.BIN`、`.RKZ`、`BASE.RKW`
  一律**原样导出、不递归**；要拿图片请把 `files/RESOURCE/BID/BMP0.BIN` 拖给 `fuckbmp0`。
- `fuckrfw` 只解 `WFKR` 分区、分区内 RKRS / 裸图段，以及 RK26 方案的槽表与帧块。
- `fuckbmp0` 只解 `BMP0.BIN`（RKRS 容器 + 8/14 字节块头）。
- `fuckrkimg` 只解 FAT12/FAT16/FAT32 文件系统（L1：目录树 → 文件原样落盘），
  不解析盘内任何业务格式；非 FAT 结构只做加密/未知判定，不产出。
- `fuckdecomp` 只读镜像里的代码区做反编译，**不改写、不重打包**输入；格式不合闸门就整体拒绝。
- `strings` 只从任意文件里抽候选文案，不理解容器结构。

这样拆分的原因：内嵌资源的解析依赖「当前文件就是该格式的完整文件」这一前提，
在外壳里就地递归时偏移基准与完整性校验容易错位，且某一格式的解析缺陷会污染上层模块的结果。
因此**没有任何递归开关**：`UnpackOptions` 不再有 `nested` / `maxDepth` 字段，CLI 不再有
`--nested`，GUI 面板也不再提供相关复选框。要图片就自己把 `files/` 下的条目交给
`fuckbmp0` 单独解。报告里只会记录「内嵌资源 N 个已原样导出，未做二次解析」喵。

### 4.2 模块清单

| 模块 | 版本 | 输入 | 输出 | 说明 |
|------|------|------|------|------|
| `fuckrkw` | 0.0.4 | `.RKW` | 内嵌文件（原样，PNG 为 0） | KRDL 文件表 → 按原路径导出条目；不递归内嵌其它格式 |
| `fuckrfw` | 0.0.5 | `.RFW` / RK26 容器 | 分区原始文件 + PNG | WFKR 分区表 / RK26 槽表 → 逐分区落盘 → RKRS、0x200 头裸图段或 RGB565 帧序列 |
| `fuckrkimg` | 0.0.4 | 任意镜像 | 文件树 + 清单 | FAT12/16/32 → 整盘解出 `files/`；非 FAT → 只输出加密/未知判定 |
| `fuckdecomp` | 0.1.0 | SBRK 加密代码镜像 | 伪 C + GNU as + meta + 链接脚本 + 报告 | 格式闸门通过后定位代码区、切分函数并反汇编重建 |
| `fuckbmp0` | 0.0.4 | `BMP0.BIN` | PNG + 清单 | RKRS 容器 + 8/14 字节块头 + 32bit BGR / RLE 解码 |
| `strings` | 0.0.4 | 任意文件 | 文案清单（txt/csv） | 界面文案抽取与扫描，支持裸串、去重、最短长度等策略 |

每轮解包会在输出目录写 `unpack_report.txt`：识别类型、条目统计、逐条记录与告警。

### 4.3 模块契约与加载

- 契约版本 `ModuleLoader.API_VERSION = 2`，模块 `info()` 里的 `apiVersion` 必须与之相同，
  否则在列表中标记为「冲突」且不装配面板。
- 加载器只读 jar 内 `META-INF/services/rockchip.mp4.firmware.tools.api.FirmwareModule`，
  逐 jar 实例化；同一 provider 类跨 jar 只登记一次（`jpackage` 打包时 parent 与
  `URLClassLoader` 会各发现一遍，这道去重是必需的）。
- `FirmwareModule` 三个方法：`info()` / `unpack(File input, File outDir, ProgressListener progress, UnpackOptions options)` /
  `createPanel(ModuleContext ctx)`。
- 跨模块能力通过宿主注册表注入，模块之间不直接互相引用：
  - `HostRegistry.imageHost()` → `ImageHost`：把解码出的像素交给宿主统一落 PNG（core 有默认实现）；
  - `HostRegistry.resourceSink()` → `ResourceSink`：跨模块的资源投递口（`strings` 装载后提供）。
- 启动期 `ModuleCommsCheck` 会做一次**只读握手**自检：模块元数据可用性、实例 id 与 `info().id`
  一致性、`apiVersion` 匹配、图片宿主与资源投递口是否可解析，结果以 PASS / WARN / FAIL 计数
  写进主窗口日志区。它不读固件、不写盘、不建面板，纯粹确认「各模块能互相说话」。

---

## 5. 格式要点（实测结论）

### 5.1 RKRS 资源容器

- 容器头起点 = `"RKRS"` 魔数所在位置 **减 4**（即 `+0x00` 为 `0x28`，`+0x04` 为 `RKRS`）。
- `+0x30` = 索引表偏移（常见 `0x800`），`+0x3C` = 条目数，`+0x42` = BID 基值（常见 `0xB000`）。
- 索引项 8 字节一条：`length(int32)` + `offset(int32)`；**块定界应以相邻 offset 之差为准**，
  不要依赖 `length`——该字段相对实际跨度存在固定 `-2` 偏差，末条为 `-10`（含尾部 8 字节尾签）。
- 一致性校验：`dataOff == tableOff + count * 8`；尾部常见尾签 `28 00 00 00 52 4B 52 53` 喵。

### 5.2 BMP0.BIN 图片块

- 块头有 **两种**，必须自适应，写死任一种都会整体错位：
  - **8 字节**（旧固件，样本 A 的 1270 条全部如此）：`width(u16) height(u16) depth(u16) comp(u16)`；
  - **14 字节**（RK28 SDK V1.2，样本 B 的 2624 条全部如此）：前 4 字段同上，`+8` 起再放
    `u16 mode` + `FF FF FF` + `CD CD CD CD CD CD`（mode 对 comp=5 无意义，仅作对齐/标记）。
  - RAW 类（comp 0/5）可由 `length - w*h*bpp` 唯一反推：恰等 8 或 14 直接采用；落在
    `(8,14]` 视为 8 字节头 + `0~6` 字节尾部残留；大于 14 视为 14 字节头 + 尾部残留。
  - RLE（comp 1）长度不可反推，只能看 `+8` 处 6 字节是否全 `0xCD`：命中取 14，否则取 8；
    解码未铺满时再按另一头长互试一次。
- `depth` 恒为 32：像素单元 4 字节 `B, G, R, A`（BGR 通道序，自上而下行优先，无行翻转）。
- `comp = 0` 未压缩：每像素 `B, G, R, 0x00`，第 4 字节是**填充位**（实测全 0），不是 alpha，
  当 alpha 用会让整幅图全透明；导出时统一补 `A=255`。
- `comp = 5` 未压缩但第 4 字节是**真实 alpha**（0~255 梯度），必须原样保留，
  既不能补 255，也不能参与色键改写。
- `comp = 1` 为 RK 非标准 RLE，token 仍是 4 字节 `B, G, R, count`，`count` 必须按**无符号**读：
  - `count = 0x01..0xFE`：该 BGR 重复 `count` 次；
  - `count = 0xFF`：扩展计数，后跟 4 字节**小端 uint32 `v`**，本次游程 `255 + v`
    （实测单次最长 95745，u8/u16 都读不下）；
  - `count = 0x00`：流终结符（数据尾部恒有 4 字节零），不产生像素。
  - 游程**跨行连续**（207 条 RLE 中 173 条的单个游程大于图宽），必须往一条线性的 `w*h`
    缓冲里连写，不能按行重置或截断；解完必须恰好铺满 `w*h`。
- 纯品红 `FF00FF` 为透明色键：只把 `alpha` 置 0，**RGB 原样保留**（导出像素为 `(255,0,255,0)`）。
  判定必须**逐像素、按 4 字节边界**做；用跨像素的字节模式扫描（如正则 `FF 00 FF ?`）
  会把上一像素的 `A` 与下一像素的 `B/G` 凑成假品红，连带污染第三个通道。

> 上述语义为两批真机样本全量对拍结论：样本 A（1270 条 / 8 字节头 / comp 0:1063、1:207）
> 与样本 B（2624 条 / 14 字节头 / comp 0:842、1:402、5:1380）均与独立参考解码器逐条像素
> MD5 **零差异**，样本 B 的 8 个金标准 MD5 探针全部命中。仍缺第三方资料佐证；
> 遇到异常图块时优先怀疑此处喵。

### 5.3 .RKW 资源包

- 头 `KRDL`；文件表条目含 `name(定长) + offset + size + type`，扫描需同时满足三条约束：
  `buf[i-1] == 0`、`buf[i+nextName]` 为可打印字符、`type ∈ 1..4`。
- 条目绝对地址 = **容器起始偏移 + 条目相对偏移**（`delta` 因样本而异，**不可写死**）。
- 去重键取 `name|offset|size`；条目按原相对路径（如 `RESOURCE/BID/BMP0.BIN`）导出。
  内嵌的其它格式**一律不递归**，交由对应模块单独处理（见 §4.1），无开关可改。

### 5.4 .RFW 整机固件

- 头 `WFKR`，分区表给出各分区 `offset/length`；先按分区原样落盘（便于回溯），
  再在分区数据内尝试 RKRS 容器；无容器则按“0x200 头裸图段”启发式扫描。
- 裸图段判据（当前校正版，2026-10-18）：
  - 单条记录长度 = `(0x200 + w*h*2 + 3) & ~3`（4 字节对齐；按 0x200 对齐会让部分分区整段断链归零）；
  - 宽高范围 `4..1024`；下界 4 是为了剔除由像素数据误判出的 1x1 / 1x2 退化伪头（8x8、16x16 这类真实图标仍保留）；
  - 记录必须**紧邻成链**，段内 `≥3` 条且总字节 `≥100KB` 才收段，收段后直接跳到段尾继续扫；
  - 记录头的 `+4` 处 u16 字段（记作 `f3`）在真实 UI 记录上恒为 `0x0018`，但它只覆盖部分分区
    （`part2`/`part3` 的前 31 张），其余资源取值为 `w`、`h` 或随机值。因此 **`f3==0x18` 只作可信度诊断，
    不作硬过滤**，否则会连带丢掉非 0x18 族的真实资源。

  样本 `ROCK.RFW` 据此得 4 分区 118 张，分区分布 `[6, 6, 53, 53]`。
- **可信段诊断**：`unpack_report.txt` 会逐段给出 `f3` 值与取值种类数，并汇总
  `裸图段 N 段 / M 张（可信段 a 段 / b 张）`；`f3` 整段同族且等于 `0x0018` 的段记为“可信”，
  其余标为“疑似伪段”并仍照常导出（不删数据，留待人工复核）。
  `ROCK.RFW` 实测：`part2`、`part3` 各 10 段 53 张，可信段均为 3 段 31 张；
  `part0`、`part1` 各 6 张**全部落在疑似伪段**（图像判读为噪声，非 UI）。
- 交叉校验：`part2` 与 `part3` 内容互为镜像，`--selftest` 会比对两者导出的尺寸序列，
  要求同位置一致率 ≥90%（实测 94%）。**可信段部分两者 31/31 完全一致，连 PNG 字节数都相同**；
  剩余 3 处不一致已定位为数据本身差异，非判据问题：
  - `part2`/`part3` 逐字节比对，在相对偏移 `0x850000..0xbef000` 存在约 3.5MB 真实内容差异
    （两分区并非 100% 同源），`0xbef000` 之后才完全一致；
  - 伪段区域（无 `0x0018` 头）的链式收段会让扫描进度产生相位差，`part2` 先在某处收段
    就跳过了 `part3` 才收段的那一段，于是同一区域被切出不同组合的伪头。
  这比追一个绝对张数更能反映判据是否稳定喵。

#### 5.4.1 RK26 方案（`ROCK26` / `IsResV4` 容器）

`fuckrfw` 除 WFKR 外还处理 RK26 的资源容器，判据同样按结构而不是按文件后缀：

- **槽表**：文件头 `0x40`，`0x280` 起 65 个槽，每槽 16 字节小端 `u32 flag | u32 offset | u32 size | u32 attr`。
  跳过的槽：`flag == 0`、`size == 0`、越界、`(offset,size)` 重复（后者记别名）；
  剩余槽按顺序必须首尾相接，末项末端落在文件尾部 16 字节内即视为闭合。
- **四级检测**：L0 头部版本串 → L1 槽表基址 → L2 槽合法性 → L3 闭合校验；
  L0/L1 都对不上但 L2/L3 成立时**仍按 RK26 处理**（头部魔数被改坏的兜底）。
- **帧块**：RK26 的帧块是整屏 RGB565 大端连续帧，块内帧数 = `块大小 / (宽*高*2)`。
  判据不依赖块号，只看数据结构：帧周期整除、帧数落在合理区间、相邻帧高度相似
  （U 盘式 UI 动画逐帧变化很小）。同一套判据也顺带判断「这块到底是不是被加密了」。
- **目标机型**：同一固件可能对应多个屏幕配置，CLI 用 `--rk26-targets` 指定，
  GUI 走目标选择对话框（`Rk26TargetDialog`），选择结果由 `Rk26Prefs` 记住。
- 抽出的帧交给 `Rk26ImageBridge` 走宿主图片通路落 PNG，文本部分由 `Rk26TextExtractor` 单独导出。

### 5.5 FAT 镜像（L1 解包）

- 只按 BPB 走，**不猜分区表**：`0x0B` 扇区字节、`0x0D` 扇区/簇、`0x0E` 保留扇区、
  `0x10` FAT 份数、`0x11` 根目录项数、`0x13` / `0x16` 为 16 位总扇区（为 0 时取 `0x20` 的 32 位值）；
  FAT 位宽由簇数反推：`< 4085` → FAT12，`< 65525` → FAT16，否则 FAT32。
- 数据区起点 = `(保留扇区 + FAT 份数 × 每 FAT 扇区数) × 扇区字节 + 根目录扇区数 × 扇区字节`；
  簇 `N` 物理位置 = `数据区起点 + (N - 2) × 簇字节`。**根目录不在簇区**（FAT12/16），
  必须先按固定偏移读，不能当普通目录走簇链。
- FAT12 表项为 12 bit 打包：`off = N + (N >> 1)`，奇数项取高 12 位、偶数项取低 12 位。
- 长文件名：`0x0F` 属性项的 `byte0` 低 5 位是序号，**必须按序号升序重排后再拼 UTF-16LE**
  （磁盘上是从高序号往低写的），`byte0 & 0x40` 标记最后一片；短名大小写标志在 `+0x0C`：
  `0x08` 只小写基名、`0x10` 只小写扩展名，**两者独立**，一起小写会把 `MUSIC1.MP3` 变成 `music1.mp3`。
- 目录一律**按簇链逐簇拼接**后再按 32 字节切项。禁止「首簇 + 顺序读下一簇」：
  真机 `RKmidity/BANK0` 就跨 2 簇且两簇在物理上不相邻，顺序读会读到别的文件内容。
- 簇链必须维护 `visited` 集合与深度上限（当前 12 层）：坏镜像里存在 `A→B→A` 的自环，
  无保护会无限递归。命中环记 `DIR-LOOP` 跳过，并计入异常统计。
- 条目 `size == 0` 直接建空文件、不读簇（`first_clus` 此时可能是 0 或残留值）。
- 输出布局：`<out>/files/<原路径>`，可选 `<out>/dump_manifest.csv`
  （`path,size,first_clus,read_bytes,md5`）与 `<out>/text/`（`.txt/.ime/.cfg/.rkz` 的 UTF-8 副本，
  原文件保留）。

**L1 门禁**（真机 `S39_10.b08.img`，213,909,536 B，FAT16 / 簇 4096 B）：

| 指标 | 期望 |
|------|------|
| 目录数 | 22 |
| 文件数 | 292 |
| 文件总字节 | 192,550,327 |
| 校验异常 | 0 |
| 顶层条目 | 10（7 目录 + 3 文件） |

实测该镜像与独立参考解码器 `tools\fat_ref.py` 的 292 条清单（路径 / 大小 / 首簇 /
实读字节 / MD5）**零差异**，抽样文件与同镜像手工导出树逐字节一致；
合成镜像（LFN 中文长名、跨簇目录、`size == 0`、`A→B→A` 目录环）亦零差异喵。

### 5.6 SBRK 加密代码镜像：L0–L3 格式闸门

`fuckdecomp` 面对的是「只取出来的代码/资源段」，没有外层封装告诉你它是谁，所以既不猜格式、
也不硬啃：先过四道闸门，过不了就整体拒绝、**一个字节都不落盘**。

| 闸门 | 判据 | 失败错误码 |
|------|------|-----------|
| L0 长度 | 文件 ≥ `0x200`；读段不越界 | `E_TRUNCATED` / `E_IO` |
| L1 魔数 | 命中 `KRDL` / `RKRS` / `WFKR` / `ROCK26` / `IsResV4` / `BMP0`；否则再按「裸 ARM 代码段」特征兜底 | `E_FORMAT_MAGIC` |
| L2 头与表 | 段表 / 槽表自洽不越界；`loadBase ∈ 0x60000000..0x61FFFFFF`；声明长度 ≤ `0x6000000` 且 ≤ 文件长度 + `0x10` 容差；段数 ≤ 16；头长 `0x2C` 或 `0x80` | `E_FORMAT_HEADER` / `E_FORMAT_TABLE` |
| L3 代码区可解码 | 代码区内**合法 ARM 指令率 ≥ 95%**，且 `bl` 目标落在镜像映射区的比例 **≥ 90%** | `E_FORMAT_CODEDEC` |

- **裸代码段兜底**：没有已知魔数时，若文件开头 `0x20000` 以内就出现高密度合法 ARM 指令、
  且能对齐成一个连续代码区，则以 `0x60000000` 为虚拟基址按 `BARE_CODE` 处理；
  纯随机数据、全零、伪头都会在这里被挡掉。
- **虚拟地址口径**：`VA = loadBase + (fileOff - dataOff)`。早前用代码区起点对齐段基址算 VA，
  会让 `bl` 落点整体偏移、把合法镜像误判成解码失败；现在统一按段内偏移换算，`bl` 落点改按
  **整份镜像的段表扁平映射**判定，不再只看本段 `[base, base+dataLen)`。
- **为什么值得这么严**：这些闸门就是「这份二进制到底是不是那台机器的代码」的唯一证据链。
  闸门一松，后面反编译出的东西全是幻觉；宁可在门口拒绝，也不产出看起来很像的垃圾。
- **实测拒绝能力**：`a.pdf`、`a.zip`、`random.bin`、`zeros.bin`、`badmagic.bin` 全被
  `E_FORMAT_MAGIC` 挡下；伪 `KRDL` 头 + 随机体（`fakehdr.bin`，`base=0x0` 不在
  `0x60000000` 段）被 `E_FORMAT_HEADER` 挡下；截断到 256 B 的 `trunc.raw` 被 `E_TRUNCATED` 挡下。
  **7 个反例全部 REJECTED，零落盘喵。**

### 5.7 反编译产物

闸门通过后：定位代码区 → 按 ARM 序言与跳转边界切分函数 → 逐函数反汇编 → 落盘。
产物统一在 `<out>/reconstructed/` 下：

| 产物 | 内容 |
|------|------|
| `src/<chunkBase:08x>.c` | 伪 C：逐函数的指令流、地址注释、MMIO 访问标注。分片 `0x20000`，一片一文件、**函数不跨片**，便于按地址定位，也能被 gcc 单独吃下去 |
| `asm_gnu/<chunkBase:08x>.s` | 同分片的 GNU as 汇编 |
| `meta/functions.csv` | 函数表：序号、起始 VA、结束 VA、指令数 |
| `meta/callgraph.txt` | 调用图：`caller -> callee @ 调用点 VA` |
| `meta/chunks.csv` | 分片表：序号、起始/结束 VA |
| `meta/mmio_candidates.csv` | MMIO 候选地址与命中次数（上限 2000 条，按命中排序） |
| `linker/s9.ld` | 按镜像段表生成的链接脚本，便于二次分析 |
| `decomp_report.md` | 闸门判定、解码率、`bl` 落点比例、函数/序言/边计数、未解析 `bl`、耗时 |

伪 C 是「反汇编 + 结构重建」，不是把机器码还原成高级语言：它保留了每条指令、基本块注释与
外设访问标注，可以读、可以对拍、可以拿来定地址，但**不保证能编出语义等价的可执行体**喵。

---

## 6. 回归基线

`baseline/baseline.json` 固定样本 MD5 与期望计数，`--selftest` 会逐项比对
（MD5、识别类型、PNG 数、导出文件数、分区分布、加密标记）。

外壳类模块（`fuckrkw`）自身 PNG 恒为 0，光看计数无法发现内容漂移，因此额外校验
**`files/` 目录指纹**（`filesFingerprint`）：把 `files/` 下所有文件按相对路径排序，
逐条混入 `相对路径|字节数|文件内容` 做 MD5。二阶段再取其中内嵌的 `BMP0.BIN`
交给 `fuckbmp0` 参照解一遍（`then` 块），但**该结果的张数不参与门禁**，仅作参照——原因见 §7 第 7 条。

| 样本 | MD5 | 模块 | 期望 |
|------|-----|------|------|
| `ROCK.RFW` | `422f197b5e52085250ee7ad4e11abd56` | fuckrfw | PNG 118，分区 `[6, 6, 53, 53]`，part2/part3 镜像 ≥90% |
| `OPPOS9.RKW` | `2b49dedd47aabc41d03ab1073122dde7` | fuckrkw | 文件 29，PNG 0，`files/` 指纹固定；二阶段 `files/RESOURCE/BID/BMP0.BIN` 参照 618 张 |
| `BMP0.BIN` | `e6ee01f2482fd19718b85be36ec7359b` | fuckbmp0 | PNG 1270 |
| `U6.BIN` | `92dee7a1fbd7ac65e3b612b383044678` | fuckrkimg | 加密，PNG 0 |
| `Image.code.bin` | `b6a3fa75a001e678a9db813560a99616` | fuckrkimg | 加密，PNG 0 |

本地验证：`--selftest` → `PASS 6 / FAIL 0`，退出码 0（第 6 项为 `BigFile` 读满校验）；
模块加载自检为 **6 / 6 OK**。这一行全部通过的时候，小澪才敢说这一版是稳的喵。

反编译模块的实测口径（不走 `--selftest`，直接 `--headless --module fuckdecomp` 跑）：

| 样本 | 大小 | 闸门 | 解码率 | `bl` 落点 | 代码区 | 函数 | 序言 | 调用边 | 未解析 `bl` | 耗时 |
|------|------|------|--------|-----------|--------|------|------|--------|-------------|------|
| `OPPOS9.RKW` | 23,042,916 B | OK | 96.75% | 100.00% | `0x3af8..0x10618`（52000 B） | 212 | 161 | 788 | 144 | 832 ms |
| `SETUP.RKW` | 51,960,488 B | OK | 95.41% | 99.88% | `0x206c..0x10584`（58648 B） | 248 | 190 | 914 | 242 | 925 ms |
| `BASE.RKW` | 3,777,828 B | OK | 96.70% | 100.00% | 多段主段 | 8529 | 6680 | 40105 | 4818 | 4277 ms |

`BASE.RKW` 连跑两次，44 个产物文件 MD5 全部相同（幂等）；CLI 端到端三次均 `exit=0`。

换固件后可先用参考解码器对拍，确认是解码缺陷还是新格式：

```bat
python tools\bmp0_ref.py samples\BMP0.BIN --out temp\ref.txt
python tools\bmp0_ref.py G:\RESOURCE\BID\BMP0.BIN --verify temp\java.txt

:: FAT 镜像：先用 GUI 勾选「导出清单」，再拿清单对拍
python tools\fat_ref.py "<镜像>" --manifest temp\fat_ref.csv
python tools\fat_ref.py "<镜像>" --verify "<解包目录>\dump_manifest.csv"
```

---

## 7. 已知限制

以下是目前还没搞定、或者不敢打包票的地方，动手前请先看一遍：

1. **不支持加密镜像**：`U6.BIN`、`Image.code.bin` 这类镜像仅识别为 `ENCRYPTED` 并退出，
   不做解密。判定依据为熵值、零字节比、可打印率与游程密度的组合，属于启发式，可能误判。
2. **裸图段识别是启发式**：`0x200` 记录头没有魔数，判据由阈值决定，张数会随实现细节漂移
   （曾出现 118~183 张的不同结果）。当前判据见 §5.4，并辅以 part2/part3 镜像一致率门禁；
   修改判据后必须人工检查产物可读性，再更新基线。
   报告里的“可信段 / 疑似伪段”只是基于 `f3` 字段的诊断口径，**不是判据**：
   `part2`/`part3` 的 31 张可信图已人工确认是真实 UI，`part0`/`part1` 的 12 张全部落在伪段，
   该结论可直接用来判断后续改动是否把真图挤出可信集。
3. **裸图段像素格式未完全确定**：实测同一固件内不同分辨率对 565 / 555 / BGR 的平滑度表现不一，
   当前统一按 565 + BGR + 0x200 偏移导出，个别图块可能出现色偏。
4. **FAT L1 已实测，L2 未做**：`core/Fat.java` 的 FAT12/16/32 读取路径已在真机 FAT16 镜像
   （§5.5 门禁）与合成镜像上通过，并与 `tools\fat_ref.py` 全量清单对拍零差异；但**不做分区表
   探测**（镜像须是分区起始处的裸 FAT 卷）、不恢复已删除项、不处理跨盘 .img 内的多分区，
   这些属 L2，未实现。
5. **BMP0 语义为实测推断**：`count` 的无符号游程、`0xFF` + 小端 u32 扩展计数、`0x00` 终结符、
   8/14 字节双头自适应与洋红色键规则均来自实测（样本 A 1270 条 + 样本 B 2624 条全量与独立
   参考解码器像素 MD5 一致），尚缺第三方资料佐证；换固件后若出现整批花屏，先查 §5.2 的块头判据。
6. **仅覆盖 RK27 / RK28 / RK26 早期方案**，不保证兼容 RK29+ 的资源格式；反编译假定目标为 ARM32。
7. **`BMP0.BIN` 花屏缺陷已修复（2026-10-18）**：原实现把 RLE 的 `0xFF` 扩展计数当单字节游程、
   把未压缩块的第 4 字节填充位当 alpha、把块头写死 8 字节、色键按跨像素字节模式匹配，
   导致含扩展游程的图块整幅错位、未压缩图块全透明、14 字节头样本整体错位、部分图块通道被清零。
   现按 §5.2 的实测语义解码，两批真机样本全量对拍均通过：
   - 样本 A（1270 条 / 8 字节头）：逐条像素 MD5 与参考解码器完全一致，抽样 10 条 PNG 逐像素无差异
     （透明像素为 `(255,0,255,0)`），指纹门禁更新为 `3228c404…`；
   - 样本 B（2624 条 / 14 字节头 / comp 5:1380）：逐条像素 MD5 零差异，8 个金标准 MD5 全部命中，
     导出 2624 张 PNG。

   二阶段（`files/RESOURCE/BID/BMP0.BIN`）张数 618 仍只作参照告警——该内嵌样本尚未做逐条对拍。
8. **反编译只处理主段**：多段镜像目前只反编译主段（段 0）。`OPPOS9.RKW` 与 `SETUP.RKW` 都是
   3 段镜像，段 1、段 2 各自定位出约 913 KB 代码区，尚未导出。是否改为「按代码区最长段选主段」
   或「全量多段导出」属功能扩展，会改变闸门校验对象、分片命名与链接脚本的 region 结构，
   等排期，不做静默改动。
9. **伪 C 不是完整反编译**：不还原控制流到高级语句、不做类型推断、不追求可重编译；
   `mmio_candidates.csv` 由指令里的字面地址统计而来，是候选而非结论。
10. **RK26 判据同样偏启发式**：槽表闭合与帧块相似度都是结构推断，遇到头部被改坏或
    非标准屏参的固件，需要人工用 `--list` 先看探测结论，再决定是否全量跑喵。

---

## 8. Windows 自包含 EXE 打包

把工程打成**目标机器无需安装 Java** 的测试版，产物为 app-image 目录加一个 zip。

```bat
pack_exe.bat            :: 构建 jar、裁剪运行时、打 app-image、压缩
pack_exe.bat samples    :: 同上，并把 samples\ 一并塞进包里（体积增加约 88MB）
```

流程与产物：

| 步骤 | 做什么 | 产物 |
| --- | --- | --- |
| 1 | 调 `build.bat` 编译打包 | `dist\boot.jar`、`dist\main\*.jar`（4 个）、`dist\other\*.jar`（2 个） |
| 2 | `jlink` 裁剪运行时（`java.base` / `java.desktop` / `java.logging`） | `build\exe\runtime`（约 48MB） |
| 3 | 从 `build\bootjar` 重建 `boot.jar`，准备 `main\` / `other\` 布局 | `build\exe\pkg` |
| 4 | `jpackage --type app-image` | `build\exe\out\RockChip_MP4_Firmware_tools\` |
| 5 | 复制包内说明、可选样本 | `README_EXE.txt`、`samples\` |
| 6 | 压缩 | `dist\exe\RockChip_MP4_Firmware_tools-0.0.4Beta-win-x64.zip` |

打包要点：

1. **`--input` 只放 `boot.jar`，模块 jar 走 `--app-content`。** `jpackage` 会把 `--input`
   目录下所有 jar 写进 `app.classpath`；若模块 jar 也在其中，`ServiceLoader` 会先经 parent
   发现一遍、再经 `URLClassLoader` 发现一遍，同一模块登记两次，后半批全部被判成
   「模块 id 冲突」。`ModuleLoader` 另加了按 provider 类名去重，双保险。
2. **两个启动器**：`RockChip_MP4_Firmware_tools.exe`（GUI，无控制台）与
   `RockChip_MP4_Firmware_tools-cli.exe`（`win-console=true`，供 `--list-modules` /
   `--selftest` / `--headless` 看输出）。
3. **运行时不匹配不影响兼容性**：字节码仍是 `--release 8`，只是运行在裁剪过的 Java 21
   runtime 上；`jlink` 出的镜像不是 JRE 8，若出现 AWT/Swing 外观差异属预期。
4. `boot.jar` 由 `build\bootjar` 重新打包而非复制 `dist\boot.jar`，因此 GUI 开着（占用
   `dist\boot.jar`）时本步骤仍可继续；但 `build.bat` 自身会失败，打包前请先关掉窗口。

验证口径（在剥离 `PATH` / `JAVA_HOME` 中所有 Java 项的环境下实测）：
`--list-modules` 6 加载 / 0 失败；`--selftest` PASS 6 / FAIL 0；
`--headless --module fuckbmp0 --in samples\BMP0.BIN` 输出 1270 张 PNG；
`--headless --module fuckdecomp --in samples\OPPOS9.RKW` 闸门 OK 并产出重建目录；
`--smoke` 窗口可见、无残留非守护线程喵。

---

## 9. 许可

本项目以 **GNU General Public License v3.0（GPL-3.0）** 发布，全文见 [LICENSE](LICENSE)。

这意味着：

- 你可以自由使用、修改、分发本程序，包括商业用途；
- 但**分发修改版或衍生作品时，必须同样以 GPL-3.0 开源完整对应源代码**，并保留版权声明；
- 软件按「现状」提供，不附带任何担保。

如果你要把本项目的代码并入闭源产品，GPL-3.0 不允许；这种情况请联系作者另行协商授权。

> 仓库不附带任何厂商固件样本（`.RFW` / `.RKW` / `.BMP0.BIN` 等）。固件版权归各设备厂商所有，
> 请自行准备合法持有的样本，或在 `samples/` 下放置自己的测试文件后再跑 `--selftest`。
>
> 最后再说一次：本项目**只验证过部分固件的部分容器**（实测范围见第 6 节，边界见第 7 节），
> **无法保证 100% 成功，也不保证解出来的结果完美**。遇到解不动、解歪、花屏的固件都很正常，
> 欢迎把样本特征和日志一起提上来，我们一起把它补完善。
>
> —— 樱竺-澪晓洛（小澪喵）
