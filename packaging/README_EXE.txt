RockChip_MP4_Firmware_tools 0.0.4  —  Windows x64 自包含测试版
================================================

本测试包已内置 Java 运行时（由 JDK 21 jlink 裁剪：java.base / java.desktop / java.logging），
目标机器无需安装任何 Java 环境，解压即用。

【运行方式】

1) 图形界面
   双击 rockchip.mp4.firmware.tools.exe

2) 命令行（会附带控制台窗口，便于看输出）
   RockChip_MP4_Firmware_tools-cli.exe --list-modules                     列出模块与加载状态
   RockChip_MP4_Firmware_tools-cli.exe --selftest [--samples <目录>]      基线自检（默认读 .\samples）
   RockChip_MP4_Firmware_tools-cli.exe --headless --module <id> --in <固件> --out <目录> [--list] [--flip]
   RockChip_MP4_Firmware_tools-cli.exe --headless --module fuckdecomp --in <代码镜像> --out <目录>
                                                      [--list]  --list 只做格式闸门探测，不落盘
   RockChip_MP4_Firmware_tools-cli.exe --headless strings <文件或目录> --out <目录> [--format csv,txt,json,md]
                                                     [--lang cn|en|both] [--dedup|--no-dedup]
                                                     [--strip] [--strategies S1,S4] [--quiet]
   RockChip_MP4_Firmware_tools-cli.exe --headless rock <文件> --out <目录> [--quiet]
   RockChip_MP4_Firmware_tools-cli.exe --smoke [--in <固件>]              GUI 冒烟测试

   模块 id：fuckrkw / fuckrfw / fuckrkimg / fuckdecomp / fuckbmp0 / strings

【目录结构】

   rockchip.mp4.firmware.tools.exe            图形界面启动器
   RockChip_MP4_Firmware_tools-cli.exe        命令行启动器
   app\boot.jar          主程序
   main\*.jar            主分类模块（fuckrkw / fuckrfw / fuckrkimg / fuckdecomp）
   other\fuckbmp0.jar    BMP0 模块
   other\strings.jar     界面文案抽取模块
   runtime\              内置 Java 运行时（勿删）
   samples\              样本目录：本包未附带样本，自检前请放入
                         样本 A / 样本 B / 样本 C / 样本 D / 样本 E

   模块搜索路径为启动器所在目录下的 main\ 与 other\，新增模块 jar 直接丢进对应目录即可。

【与 java -jar 版本的关系】

   字节码仍为 Java 8（--release 8），逻辑与 dist\boot.jar 完全一致；
   区别仅是运行环境随包内置（Java 21 运行时）。已在剥离系统 PATH 中 Java 的情况下验证：
   --list-modules 6 加载 / 0 失败；--selftest PASS 6 / FAIL 0；--headless 样本 E（BMP0.BIN）输出 1270 张 PNG。

【已知限制】

   · 仅 Windows x64；exe 未做代码签名，首次运行可能触发 SmartScreen，选择"仍要运行"。
   · 内置运行时是 JDK 21 的 java.desktop，不是 JRE 8；如遇 AWT/Swing 外观差异属预期。
   · 图形界面与命令行拆成两个 exe：GUI 启动器不带控制台，命令行启动器会显示黑窗。
   · **RK26 系列等部分固件暂时不可用**：这类固件的 ROCK 头压在外层 WFKR 头之后（实测位于
     偏移 0x200），而签名判定只认文件首 4 字节，--headless rock 会直接报「未命中 ROCK 目录表」
     并以 exit 1 退出。需先自行切掉外层头（或解掉外层壳）再分析，详见发布页 README 第 7 节第 1 条。
   · 「界面文案」是 other\ 下的独立模块 jar（strings.jar），会出现在 --list-modules 里；
     ROCK 表分析目前只有命令行，没有图形界面。
   · strings 的 S4/S5/S7 各有 5000 条上限，达到即截断；加密镜像只能给判定，抽不出文案。
   · fuckdecomp 只反编译多段镜像的主段（段 0），其余段暂不导出；伪 C 是反汇编重建，不是完整反编译。
   · 界面语言在图形界面的设置窗口切换（写 Preferences），命令行无界面语言参数。
